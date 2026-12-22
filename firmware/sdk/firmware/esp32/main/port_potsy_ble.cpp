// The Potsy Link BLE port (port_potsy_ble.hpp): NimBLE GATT client on the
// Potsy Link v1 service (docs/08_ESP32_S3_BLE_SPEC.md §4). The state machine
// runs on the app thread; the NimBLE host task only posts PotsyLinkEvent /
// PotsyRx, so every App callback stays on the app thread.
#include "port_potsy_ble.hpp"

#include <cinttypes>
#include <cstdio>
#include <cstring>

#include "esp_log.h"
#include "esp_timer.h"
#include "host/ble_att.h"
#include "host/ble_gap.h"
#include "host/ble_gatt.h"
#include "host/ble_hs.h"
#include "host/ble_hs_adv.h"
#include "host/ble_hs_mbuf.h"
#include "host/ble_store.h"
#include "host/ble_uuid.h"
#include "nimble/nimble_port.h"
#include "nimble/nimble_port_freertos.h"
#include "services/gap/ble_svc_gap.h"
#include "services/gatt/ble_svc_gatt.h"
#include "store/config/ble_store_config.h"

extern "C" void ble_store_config_init(void);

#if CONFIG_BT_NIMBLE_ENABLED && (CONFIG_HG_BOARD_XIAOZHI_CUBE_154 || CONFIG_HG_BOARD_ZHENGCHEN_154)

static const char* TAG = "hg.potsyble";

namespace hgp {
namespace {

using namespace hg::potsy;

constexpr uint32_t kConnectTimeoutMs = 7000;
constexpr uint32_t kGattTimeoutMs = 10000;
constexpr uint32_t kSecureTimeoutMs = 15000;
// One bounded scan pass: a bonded phone is expected at any moment, so the pass
// restarts at once (continuous scanning, but a cancel/restart every 30 s also
// clears a controller stuck after a host reset).
constexpr uint32_t kScanWindowMs = 30000;

PotsyBle* s_link = nullptr;
std::atomic<bool> s_host_up{false};
// Host-task-only: SC evidence for this leg (a passkey action seen in
// PASSKEY_ACTION) + the passkey to inject for the current pairing window.
std::atomic<bool> s_sc_evidence{false};
std::atomic<bool> s_passkey_valid{false};
std::atomic<uint32_t> s_passkey{0};

uint32_t now_ms() { return static_cast<uint32_t>(esp_timer_get_time() / 1000); }

const char* hci_reason_name(uint16_t reason) {
  switch (reason) {
    case 0x05: return "authentication failure";
    case 0x06: return "PIN or key missing (stale bond)";
    case 0x08: return "supervision timeout";
    case 0x13: return "remote user terminated";
    case 0x15: return "remote terminated, power off";
    case 0x16: return "local host terminated";
    case 0x1a: return "unsupported remote feature";
    case 0x22: return "LMP response timeout";
    case 0x28: return "instant passed";
    case 0x3b: return "unacceptable connection parameters";
    case 0x3d: return "MIC failure";
    case 0x3e: return "failed to establish";
    default: return "other";
  }
}

int post_link(const PotsyLinkEvent& e) {
  return events::post(EventType::CopotsLink, &e, sizeof(e)) ? 0 : BLE_HS_ENOMEM;
}

bool post_rx(uint16_t conn, uint8_t which, const uint8_t* data, size_t len) {
  uint8_t buf[256];
  if (len > sizeof(buf) - 3) return false;
  buf[0] = which;  // hg::potsy::Channel
  buf[1] = static_cast<uint8_t>(conn & 0xff);
  buf[2] = static_cast<uint8_t>(conn >> 8);
  memcpy(buf + 3, data, len);
  return events::post(EventType::CopotsRx, buf, len + 3);
}

void uuid_from(const uint8_t air[16], ble_uuid_any_t& out) {
  ble_uuid_init_from_buf(&out, air, 16);
}

bool uuid_matches(const ble_uuid_t& uuid, const uint8_t air[16]) {
  ble_uuid_any_t want;
  uuid_from(air, want);
  return ble_uuid_cmp(&uuid, &want.u) == 0;
}

// ---- NimBLE host-task callbacks (host task) --------------------------------

void host_task(void*) {
  nimble_port_run();  // returns when the host is stopped
  nimble_port_freertos_deinit();
}

void host_sync_cb() {
  ble_store_config_init();  // host-side bond store (SMP bonds)
  s_host_up = true;
}

void host_reset_cb(int reason) {
  ESP_LOGW(TAG, "NimBLE host reset: %d", reason);
  s_host_up = false;
}

int gap_event_cb(ble_gap_event* ev, void*) {
  PotsyLinkEvent e;
  switch (ev->type) {
    case BLE_GAP_EVENT_CONNECT:
      if (ev->connect.status == 0) s_sc_evidence = false;  // a fresh leg
      e.conn = ev->connect.conn_handle;
      if (ev->connect.status == 0) {
        e.kind = PotsyLinkEvent::kConnected;
        e.a = ev->connect.conn_handle;
      } else {
        e.kind = PotsyLinkEvent::kConnectFail;
        e.a = static_cast<uint16_t>(ev->connect.status);
      }
      return post_link(e);
    case BLE_GAP_EVENT_DISCONNECT:
      e.kind = PotsyLinkEvent::kDisconnected;
      e.conn = ev->disconnect.conn.conn_handle;
      e.a = ev->disconnect.reason;
      return post_link(e);
    case BLE_GAP_EVENT_CONN_UPDATE: {
      ble_gap_conn_desc d;
      if (ble_gap_conn_find(ev->conn_update.conn_handle, &d) == 0) {
        ESP_LOGI(TAG, "conn params update %s (%d): itvl %u (%.2f ms), latency %u, supervision %u (%u ms)",
                 ev->conn_update.status == 0 ? "accepted" : "refused", ev->conn_update.status,
                 d.conn_itvl, d.conn_itvl * 1.25, d.conn_latency, d.supervision_timeout,
                 d.supervision_timeout * 10);
      }
      return 0;
    }
    case BLE_GAP_EVENT_DISC: {
      // Filter here: only a phone advertising the Potsy service (or named
      // "Potsy") wakes the app thread.
      ble_hs_adv_fields fields;
      if (ble_hs_adv_parse_fields(&fields, ev->disc.data, ev->disc.length_data) != 0) return 0;
      bool match = false;
      if (fields.uuids128 != nullptr) {
        for (uint8_t i = 0; i < fields.num_uuids128; ++i) {
          if (uuid_matches(fields.uuids128[i].u, kSvcUuidBytes)) {
            match = true;
            break;
          }
        }
      }
      if (!match && fields.name != nullptr && fields.name_len == 5 &&
          memcmp(fields.name, kAdvertName, 5) == 0) {
        match = true;
      }
      if (!match) return 0;
      e.kind = PotsyLinkEvent::kScanMatch;
      memcpy(e.addr, ev->disc.addr.val, 6);
      e.addr_type = ev->disc.addr.type;
      return post_link(e);
    }
    case BLE_GAP_EVENT_DISC_COMPLETE:
      e.kind = PotsyLinkEvent::kScanDone;
      return post_link(e);
    case BLE_GAP_EVENT_ENC_CHANGE: {
      // Authenticated SC encryption only: the passkey action this leg produced
      // (PASSKEY_ACTION DISP/INPUT) or the bond record's SC flag. A Just Works
      // or legacy pairing leaves both false → kEncFailed → the link drops.
      ble_gap_conn_desc d;
      if (ble_gap_conn_find(ev->enc_change.conn_handle, &d) != 0) return 0;
      ble_store_key_sec key{};
      key.peer_addr = d.peer_id_addr;
      ble_store_value_sec sec{};
      const bool sc_ok = s_sc_evidence || (ble_store_read_peer_sec(&key, &sec) == 0 && sec.sc);
      e.conn = ev->enc_change.conn_handle;
      if (ev->enc_change.status == 0 && sc_ok && d.sec_state.encrypted && d.sec_state.authenticated) {
        e.kind = PotsyLinkEvent::kEncrypted;
      } else {
        e.kind = PotsyLinkEvent::kEncFailed;
        e.a = static_cast<uint16_t>(ev->enc_change.status);
        ESP_LOGW(TAG, "encryption %s (status %d, authenticated %d, encrypted %d, sc %d)",
                 ev->enc_change.status == 0 ? (sc_ok ? "unauthenticated" : "not secure connections")
                                            : "failed",
                 ev->enc_change.status, d.sec_state.authenticated, d.sec_state.encrypted,
                 static_cast<int>(sc_ok));
      }
      return post_link(e);
    }
    case BLE_GAP_EVENT_PASSKEY_ACTION: {
      // LE Secure Connections passkey entry: the device displays the 6-digit
      // code (the same code PAIR_HELLO carries), the phone types it. Numeric
      // comparison and OOB are refused — the spec demands passkey entry.
      const uint8_t action = ev->passkey.params.action;
      if (action == BLE_SM_IOACT_DISP || action == BLE_SM_IOACT_INPUT) {
        if (!s_passkey_valid.load()) {
          ESP_LOGW(TAG, "passkey action %u without an open pairing window: dropping the leg", action);
          ble_gap_terminate(ev->passkey.conn_handle, 0x05);
          return 0;
        }
        const uint32_t pk = s_passkey.load();
        s_sc_evidence = true;
        ble_sm_io io{};
        io.action = action;
        io.passkey = pk;
        ble_sm_inject_io(ev->passkey.conn_handle, &io);
        ESP_LOGI(TAG, "passkey injected (%s)", action == BLE_SM_IOACT_DISP ? "device displays" : "device inputs");
        return 0;
      }
      ESP_LOGW(TAG, "passkey action %u refused: passkey entry only", action);
      ble_sm_io io{};
      io.action = action;
      if (action == BLE_SM_IOACT_NUMCMP) {
        io.numcmp_accept = 0;
        ble_sm_inject_io(ev->passkey.conn_handle, &io);
      }
      return 0;
    }
    case BLE_GAP_EVENT_NOTIFY_RX: {
      uint8_t buf[256];
      uint16_t n = 0;
      if (ble_hs_mbuf_to_flat(ev->notify_rx.om, buf, sizeof(buf), &n) != 0) return 0;
      const uint16_t h = ev->notify_rx.attr_handle;
      if (!s_link) return 0;
      uint8_t which = 0xff;
      if (h == s_link->h_audio_down()) which = static_cast<uint8_t>(Channel::AudioDown);
      else if (h == s_link->h_ctrl()) which = static_cast<uint8_t>(Channel::Ctrl);
      else if (h == s_link->h_ui()) which = static_cast<uint8_t>(Channel::UiState);
      else if (h == s_link->h_chat()) which = static_cast<uint8_t>(Channel::Chat);
      else if (h == s_link->h_sticker()) which = static_cast<uint8_t>(Channel::Sticker);
      else if (h == s_link->h_ota()) which = static_cast<uint8_t>(Channel::Ota);
      if (which == 0xff) return 0;
      post_rx(ev->notify_rx.conn_handle, which, buf, n);
      return 0;
    }
    default:
      return 0;
  }
}

int mtu_cb(uint16_t conn, const ble_gatt_error* err, uint16_t mtu, void*) {
  PotsyLinkEvent e;
  e.kind = PotsyLinkEvent::kMtu;
  e.conn = conn;
  e.a = err && err->status != 0 ? 0 : mtu;
  return post_link(e);
}

int svc_disc_cb(uint16_t conn, const ble_gatt_error* err, const ble_gatt_svc* svc, void*) {
  PotsyLinkEvent e;
  e.conn = conn;
  if (err && err->status == 0 && svc) {
    e.kind = PotsyLinkEvent::kService;
    e.a = svc->start_handle;
    e.b = svc->end_handle;
    const int rc = post_link(e);
    return rc == 0 ? BLE_HS_EDONE : rc;
  }
  e.kind = PotsyLinkEvent::kCharDone;  // no service: the deadline drops the leg
  e.a = err ? static_cast<uint16_t>(err->status) : static_cast<uint16_t>(BLE_HS_EDONE);
  return post_link(e);
}

int chr_disc_cb(uint16_t conn, const ble_gatt_error* err, const ble_gatt_chr* chr, void*) {
  PotsyLinkEvent e;
  e.conn = conn;
  if (err && err->status == 0 && chr) {
    if (chr->uuid.u.type != BLE_UUID_TYPE_128) return 0;
    e.kind = PotsyLinkEvent::kChar;
    e.a = chr->def_handle;
    e.b = chr->val_handle;
    memcpy(e.uuid, chr->uuid.u128.value, 16);
  } else {
    e.kind = PotsyLinkEvent::kCharDone;
    e.a = err ? static_cast<uint16_t>(err->status) : static_cast<uint16_t>(BLE_HS_EDONE);
  }
  return post_link(e);
}

int cccd_cb(uint16_t conn, const ble_gatt_error* err, ble_gatt_attr*, void*) {
  PotsyLinkEvent e;
  e.kind = PotsyLinkEvent::kCccdDone;
  e.conn = conn;
  e.a = err ? static_cast<uint16_t>(err->status) : 0;
  return post_link(e);
}

int write_cb(uint16_t conn, const ble_gatt_error* err, ble_gatt_attr*, void*) {
  PotsyLinkEvent e;
  e.kind = PotsyLinkEvent::kWriteDone;
  e.conn = conn;
  e.a = err ? static_cast<uint16_t>(err->status) : 0;
  return post_link(e);
}

}  // namespace

// ---------------------------------------------------------------------------
// PotsyBle: lifecycle

bool PotsyBle::begin(hg::Storage& storage) {
  storage_ = &storage;
  s_link = this;
  load_bond();
  ESP_LOGI(TAG, "potsy link: %s, %s", bonded_ ? "bonded" : "not bonded",
           "offline demo until a phone links");
  if (bonded_) start_nimble();
  return true;
}

void PotsyBle::load_bond() {
  const auto v = storage_->get("potsy_bonded");
  bonded_ = v && *v == "1";
}

void PotsyBle::save_bond() {
  storage_->set("potsy_bonded", "1");
  bonded_ = true;
}

void PotsyBle::clear_bond() {
  storage_->erase("potsy_bonded");
  bonded_ = false;
}

void PotsyBle::open_pairing(uint32_t now, uint32_t passkey, const std::string& code) {
  if (!nimble_inited_) start_nimble();
  s_passkey = passkey;
  s_passkey_valid = true;
  code_text_ = code;
  pairing_ = true;
  pairing_until_ms_ = now + kPairWindowMs;
  if (state_ == State::Off && s_host_up) state_ = State::Idle;
  if (state_ == State::Idle) next_dial_ms_ = now;
  ESP_LOGI(TAG, "pairing window open (120 s)");
}

void PotsyBle::cancel_pairing() {
  if (!pairing_) return;
  pairing_ = false;
  s_passkey = 0;
  s_passkey_valid = false;
  ESP_LOGI(TAG, "pairing window closed");
  if (state_ == State::Scanning) {
    ble_gap_disc_cancel();
    state_ = State::Idle;
  }
  if (state_ == State::Connecting) {
    ble_gap_conn_cancel();
    drop_link("pairing cancelled");
  } else if ((state_ == State::Up || state_ == State::Ready) && !bonded_) {
    drop_link("pairing cancelled");
  }
}

void PotsyBle::forget() {
  if (nimble_inited_) ble_store_clear();
  clear_bond();
  cancel_pairing();
  drop_link("forgotten");
}

void PotsyBle::reject_pairing() {
  // PAIR_REJECT arrives after the LE SC passkey exchange, so the SMP bond is
  // already persisted on both sides. Wipe the local record (and the NVS flag)
  // or the next pairing attempt would silently encrypt with the old LTK.
  if (nimble_inited_) ble_store_clear();
  clear_bond();
  pairing_ = false;
  s_passkey = 0;
  s_passkey_valid = false;
  drop_link("pairing rejected");
  ESP_LOGI(TAG, "pairing rejected: SMP bond cleared");
}

void PotsyBle::start_nimble() {
  if (nimble_inited_) return;
  const esp_err_t err = nimble_port_init();
  if (err != ESP_OK) {
    ESP_LOGE(TAG, "nimble_port_init: %d", err);
    return;
  }
  ble_hs_cfg.sync_cb = host_sync_cb;
  ble_hs_cfg.reset_cb = host_reset_cb;
  ble_hs_cfg.store_status_cb = ble_store_util_status_rr;
  // SMP: bonded, MITM-protected, LE Secure Connections only (scan RSP flag
  // SC only + runtime gate in ENC_CHANGE). DISPLAY_ONLY ↔ the phone's
  // KeyboardDisplay selects Passkey Entry: this device displays the 6-digit
  // code (the same code PAIR_HELLO carries) and injects it in PASSKEY_ACTION.
  ble_hs_cfg.sm_io_cap = BLE_HS_IO_DISPLAY_ONLY;
  ble_hs_cfg.sm_bonding = 1;
  ble_hs_cfg.sm_mitm = 1;
  ble_hs_cfg.sm_sc = 1;
  ble_hs_cfg.sm_our_key_dist = BLE_SM_PAIR_KEY_DIST_ENC | BLE_SM_PAIR_KEY_DIST_ID;
  ble_hs_cfg.sm_their_key_dist = BLE_SM_PAIR_KEY_DIST_ENC | BLE_SM_PAIR_KEY_DIST_ID;
  // Ask for the spec's MTU 247 (NimBLE's sdkconfig default is 256) before the
  // first exchange_mtu; the chunking helper shares the same 247 cap.
  ble_att_set_preferred_mtu(kPreferredMtu);
  // GAP/GATT server for the standard Device Name only (Android reads 0x2A00
  // from the ATT server during its pairing prompt); the Potsy characteristics
  // stay client-side.
  ble_svc_gap_device_name_set("Potsy");
  ble_svc_gap_init();
  ble_svc_gatt_init();
  nimble_port_freertos_init(host_task);
  nimble_inited_ = true;
  state_ = State::Off;
}

// ---------------------------------------------------------------------------
// The state machine (app thread)

void PotsyBle::tick(uint32_t now) {
  if (!nimble_inited_) return;
  if (state_ == State::Off) {
    if ((bonded_ || pairing_) && s_host_up) state_ = State::Idle;
    return;
  }
  if (pairing_ && now > pairing_until_ms_) {
    pairing_ = false;
    s_passkey = 0;
    s_passkey_valid = false;
    ESP_LOGI(TAG, "pairing window expired");
    if (state_ == State::Scanning) {
      ble_gap_disc_cancel();
      state_ = State::Idle;
    }
    if (state_ == State::Ready && !bonded_) drop_link("pairing expired");
  }
  switch (state_) {
    case State::Idle:
      if (s_host_up && (bonded_ || pairing_) && static_cast<int32_t>(now - next_dial_ms_) >= 0) {
        start_scan();
      }
      break;
    case State::Scanning:
      break;  // the radio scans until a match or the window closes
    case State::Connecting:
      if (deadline_ms_ && now > deadline_ms_) {
        ble_gap_conn_cancel();
        drop_link("connect timeout");
      }
      break;
    case State::Up:
      if (deadline_ms_ && now > deadline_ms_) drop_link("step timeout");
      break;
    case State::Ready:
      pump_tx();
      break;
    default:
      break;
  }
}

void PotsyBle::start_scan() {
  ble_gap_disc_params p{};
  p.itvl = 96;   // 60 ms
  p.window = 48; // 30 ms
  // Active scan: the phone may carry the service UUID in ADV_IND and the
  // name "Potsy" in its scan response (we match either).
  p.passive = 0;
  p.filter_duplicates = 1;  // one report per advertiser per pass
  const int rc = ble_gap_disc(BLE_OWN_ADDR_PUBLIC, static_cast<int32_t>(kScanWindowMs), &p,
                              gap_event_cb, nullptr);
  if (rc == 0) {
    state_ = State::Scanning;
    ESP_LOGD(TAG, "scan started");
  } else {
    next_dial_ms_ = now_ms() + backoff_;
  }
}

void PotsyBle::dial(const uint8_t addr6[6], uint8_t addr_type) {
  ble_addr_t addr{};
  memcpy(addr.val, addr6, 6);
  addr.type = addr_type;
  ble_gap_conn_params p{};
  p.scan_itvl = 96;
  p.scan_window = 48;
  p.itvl_min = 12;             // 15 ms
  p.itvl_max = 24;             // 30 ms
  p.latency = 0;
  p.supervision_timeout = 400; // 4 s
  const int rc = ble_gap_connect(BLE_OWN_ADDR_PUBLIC, &addr, 0, &p, gap_event_cb, nullptr);
  if (rc == 0) {
    state_ = State::Connecting;
    deadline_ms_ = now_ms() + kConnectTimeoutMs;
  } else {
    ESP_LOGD(TAG, "connect start: %d", rc);
    next_dial_ms_ = now_ms() + backoff_;
  }
}

void PotsyBle::drop_link(const char* why) {
  ESP_LOGI(TAG, "link down (generation %u): %s", static_cast<unsigned>(++generation_), why);
  const bool was_ready = ready_;
  ready_ = false;
  if (conn_ != 0xffff) {
    ble_gap_terminate(conn_, 0x13);
    conn_ = 0xffff;
  }
  if (state_ == State::Scanning) {
    ble_gap_disc_cancel();
    state_ = State::Idle;
  }
  h_up_ = h_down_ = h_ctrl_ = h_ui_ = h_chat_ = h_sticker_ = h_ota_ = 0;
  handles_found_ = subscribed_ = subscribed_done_ = cccd_idx_ = 0;
  encrypted_ = false;
  clear_tx();
  mtu_ = 23;
  ctrl_fr_.reset();
  ui_fr_.reset();
  chat_fr_.reset();
  sticker_fr_.reset();
  ota_fr_.reset();
  deadline_ms_ = 0;
  if (state_ != State::Off && state_ != State::Idle) {
    state_ = State::Idle;
    next_dial_ms_ = now_ms() + backoff_;
    backoff_ = backoff_ < kBackoffMaxMs / 2 ? backoff_ * 2 : kBackoffMaxMs;
  }
  if (was_ready && on_down) on_down(why);
}

void PotsyBle::session_up() {
  ready_ = true;
  state_ = State::Ready;
  deadline_ms_ = 0;
  backoff_ = kBackoffMinMs;  // a completed session resets the backoff
  ESP_LOGI(TAG, "session up: encrypted + %u notifications subscribed", subscribed_);
  // Ask for audio-friendly connection parameters if the phone imposed its own.
  ble_gap_conn_desc d;
  if (ble_gap_conn_find(conn_, &d) == 0 &&
      (d.conn_itvl < 12 || d.conn_itvl > 24 || d.supervision_timeout < 400)) {
    ble_gap_upd_params p{};
    p.itvl_min = 12;
    p.itvl_max = 24;
    p.latency = 0;
    p.supervision_timeout = 400;
    const int rc = ble_gap_update_params(conn_, &p);
    ESP_LOGI(TAG, "link params update %s (%d)", rc == 0 ? "requested" : "refused", rc);
  }
  if (on_up) on_up();
}

void PotsyBle::on_link_event(const PotsyLinkEvent& e) {
  const uint32_t now = now_ms();
  // A foreign link generation: events of a leg that already dropped must not
  // act on the current one.
  if (conn_ != 0xffff && e.conn != 0xffff && e.conn != conn_) return;
  switch (e.kind) {
    case PotsyLinkEvent::kScanMatch:
      if (state_ == State::Scanning) {
        ble_gap_disc_cancel();
        dial(e.addr, e.addr_type);
      }
      break;
    case PotsyLinkEvent::kScanDone:
      if (state_ == State::Scanning) {
        state_ = State::Idle;
        if (bonded_ || pairing_) {
          next_dial_ms_ = now;  // continuous scanning while a phone is expected
        } else {
          next_dial_ms_ = now + backoff_;
          backoff_ = backoff_ < kBackoffMaxMs / 2 ? backoff_ * 2 : kBackoffMaxMs;
        }
      }
      break;
    case PotsyLinkEvent::kConnected:
      conn_ = e.a;
      state_ = State::Up;
      handles_found_ = subscribed_ = subscribed_done_ = 0;
      encrypted_ = false;
      ready_ = false;
      deadline_ms_ = now + kGattTimeoutMs;
      if (ble_gattc_exchange_mtu(conn_, mtu_cb, nullptr) != 0) drop_link("mtu start failed");
      break;
    case PotsyLinkEvent::kConnectFail: {
      char why[48];
      snprintf(why, sizeof(why), "connect failed (status %d)", e.a);
      drop_link(why);
      break;
    }
    case PotsyLinkEvent::kDisconnected: {
      const bool stale_bond_leg = e.a == 0x06 && bonded_ && !pairing_;
      char why[64];
      snprintf(why, sizeof(why), "disconnected: 0x%02x %s", e.a, hci_reason_name(e.a));
      if (stale_bond_leg) {
        // The phone dropped us because its bond is gone ("PIN or key missing"):
        // forget the local SMP record and both bond flags so the next attempt
        // is a fresh pairing instead of an endless retry loop.
        handle_stale_bond(why);
        break;
      }
      drop_link(why);
      break;
    }
    case PotsyLinkEvent::kMtu:
      mtu_ = e.a >= 23 ? e.a : 23;
      ESP_LOGI(TAG, "mtu %u", mtu_);
      if (state_ == State::Up && handles_found_ == 0) {
        ble_uuid_any_t u;
        uuid_from(kSvcUuidBytes, u);
        if (ble_gattc_disc_svc_by_uuid(conn_, &u.u, svc_disc_cb, nullptr) != 0) drop_link("disc failed");
      }
      break;
    case PotsyLinkEvent::kService:
      if (ble_gattc_disc_all_chrs(conn_, e.a, e.b, chr_disc_cb, nullptr) != 0) drop_link("chr disc failed");
      break;
    case PotsyLinkEvent::kChar: {
      uint16_t* handle = nullptr;
      if (memcmp(e.uuid, kAudioUpUuidBytes, 16) == 0) handle = &h_up_;
      else if (memcmp(e.uuid, kAudioDownUuidBytes, 16) == 0) handle = &h_down_;
      else if (memcmp(e.uuid, kCtrlUuidBytes, 16) == 0) handle = &h_ctrl_;
      else if (memcmp(e.uuid, kUiStateUuidBytes, 16) == 0) handle = &h_ui_;
      else if (memcmp(e.uuid, kChatUuidBytes, 16) == 0) handle = &h_chat_;
      else if (memcmp(e.uuid, kStickerUuidBytes, 16) == 0) handle = &h_sticker_;
      else if (memcmp(e.uuid, kOtaUuidBytes, 16) == 0) handle = &h_ota_;
      if (handle && *handle == 0 && e.b != 0) {
        *handle = e.b;
        ++handles_found_;
      }
      break;
    }
    case PotsyLinkEvent::kCharDone:
      if (e.a != BLE_HS_EDONE || handles_found_ != 7) {
        char why[48];
        snprintf(why, sizeof(why), "no chars (%u/7, status %u)", handles_found_, e.a);
        drop_link(why);
        break;
      }
      // Subscribe to the six phone→device characteristics over their CCCDs;
      // AUDIO_UPLINK is written, never subscribed. One write at a time: the
      // GATTC proc pool is 4 and ATT allows one outstanding request anyway.
      subscribed_done_ = 6;
      subscribed_ = 0;
      cccd_idx_ = 0;
      deadline_ms_ = now + kGattTimeoutMs;
      write_next_cccd();
      break;
    case PotsyLinkEvent::kCccdDone:
      if (e.a != 0) {
        drop_link("cccd failed");
        break;
      }
      ++subscribed_;
      if (subscribed_ < subscribed_done_) {
        write_next_cccd();
        break;
      }
      if (encrypted_) {
        session_up();
        break;
      }
      // A bonded reconnect restores encryption from the stored LTK; if the
      // local bond record is gone, pairing would stall with no passkey window.
      if (!pairing_) {
        ble_gap_conn_desc d{};
        ble_store_key_sec key{};
        ble_store_value_sec sec{};
        bool have_bond = false;
        if (ble_gap_conn_find(conn_, &d) == 0) {
          key.peer_addr = d.peer_id_addr;
          have_bond = ble_store_read_peer_sec(&key, &sec) == 0 && sec.ltk_present;
        }
        if (!have_bond) {
          handle_stale_bond("bonded flag without an SMP record");
          break;
        }
      }
      deadline_ms_ = now + kSecureTimeoutMs;
      if (ble_gap_security_initiate(conn_) != 0) drop_link("security failed");
      break;
    case PotsyLinkEvent::kEncrypted:
      encrypted_ = true;
      if (subscribed_done_ != 0 && subscribed_ == subscribed_done_) session_up();
      break;
    case PotsyLinkEvent::kEncFailed: {
      // A stale peer bond (the phone forgot us, or its keys no longer match)
      // must not loop forever: drop the SMP record and both bond flags so the
      // next leg pairs fresh instead of retrying an LTK the phone rejected.
      handle_stale_bond("encryption failed");
      break;
    }
    case PotsyLinkEvent::kWriteDone:
      if (e.a != 0) {
        drop_link("write failed");
        break;
      }
      tx_busy_ = false;
      pump_tx();
      break;
  }
}

void PotsyBle::write_next_cccd() {
  const uint16_t handles[6] = {h_down_, h_ctrl_, h_ui_, h_chat_, h_sticker_, h_ota_};
  if (cccd_idx_ >= 6) return;
  const uint16_t h = handles[cccd_idx_];
  if (h == 0) {
    drop_link("cccd handle missing");
    return;
  }
  const uint8_t cccd[2] = {0x01, 0x00};  // notifications
  if (ble_gattc_write_flat(conn_, static_cast<uint16_t>(h + 1), cccd, sizeof(cccd), cccd_cb, nullptr) != 0) {
    drop_link("cccd refused");
    return;
  }
  ++cccd_idx_;
}

void PotsyBle::handle_stale_bond(const char* why) {
  ble_gap_conn_desc d{};
  if (conn_ != 0xffff && ble_gap_conn_find(conn_, &d) == 0) ble_store_util_delete_peer(&d.peer_id_addr);
  clear_bond();
  if (on_bond_lost) on_bond_lost();
  drop_link(why);
}

void PotsyBle::on_rx(const uint8_t* data, size_t len) {
  if (len < 3 || conn_ == 0xffff || !ready_) return;
  const uint8_t which = data[0];
  const uint16_t conn = static_cast<uint16_t>(data[1] | (data[2] << 8));
  if (conn != conn_) return;  // traffic of a dead leg never crosses
  data += 3;
  len -= 3;
  const auto ch = static_cast<Channel>(which);
  if (ch == Channel::AudioDown) {
    if (on_audio) on_audio(data, len);
    return;
  }
  std::vector<uint8_t> frame;
  Framer* fr = nullptr;
  switch (ch) {
    case Channel::Ctrl: fr = &ctrl_fr_; break;
    case Channel::UiState: fr = &ui_fr_; break;
    case Channel::Chat: fr = &chat_fr_; break;
    case Channel::Sticker: fr = &sticker_fr_; break;
    case Channel::Ota: fr = &ota_fr_; break;
    default: break;
  }
  if (!fr) return;
  // One notification may carry the tail of one frame and more whole frames:
  // drain every complete frame from the buffer before returning.
  bool got = false;
  bool first = true;
  do {
    got = fr->feed(first ? data : nullptr, first ? len : 0, frame);
    first = false;
    if (!got) break;
    if (ch == Channel::Ctrl) {
      if (on_ctrl) on_ctrl(frame.data(), frame.size());
    } else if (on_json) {
      on_json(ch, std::string_view(reinterpret_cast<const char*>(frame.data()), frame.size()));
    }
  } while (got);
}

// ---------------------------------------------------------------------------
// Outbound writes (app thread). One ATT write-with-response in flight at a
// time: NimBLE's GATTC proc pool is 4 and the ATT protocol allows only one
// outstanding request, so a 2048-byte JSON frame (9 chunks) or a burst of
// CTRL/audio writes is queued and pumped chunk by chunk from kWriteDone.

bool PotsyBle::send(Channel ch, const uint8_t* payload, size_t len) {
  if (!ready_ || conn_ == 0xffff) return false;
  if (txq_.size() >= kTxQueueMax) return false;
  TxItem it;
  it.ch = ch;
  if (ch == Channel::AudioUp) {
    if (h_up_ == 0 || !payload || len == 0) return false;
    // Raw Opus, one packet per write, within the ATT payload budget.
    const size_t att = mtu_ > 3 ? static_cast<size_t>(mtu_ - 3) : 20;
    if (len > att) return false;
    it.bytes.assign(payload, payload + len);
  } else {
    size_t cap = 0;
    switch (ch) {
      case Channel::Ctrl: cap = kCtrlCap; break;
      case Channel::UiState:
      case Channel::Chat:
      case Channel::Sticker:
      case Channel::Ota: cap = kJsonCap; break;
      default: return false;
    }
    if (!payload || len == 0 || len > cap) return false;
    it.bytes.resize(len + 2);
    it.bytes[0] = static_cast<uint8_t>(len & 0xff);
    it.bytes[1] = static_cast<uint8_t>((len >> 8) & 0xff);
    memcpy(it.bytes.data() + 2, payload, len);
  }
  txq_.push_back(std::move(it));
  pump_tx();
  return true;
}

bool PotsyBle::pump_tx() {
  if (!ready_ || tx_busy_ || conn_ == 0xffff) return false;
  while (!txq_.empty()) {
    TxItem& it = txq_.front();
    if (it.ch == Channel::AudioUp) {
      if (h_up_ == 0) {
        txq_.pop_front();
        continue;
      }
      const size_t att = mtu_ > 3 ? static_cast<size_t>(mtu_ - 3) : 20;
      if (it.bytes.empty() || it.bytes.size() > att) {
        txq_.pop_front();
        continue;
      }
      int rc = ble_gattc_write_no_rsp_flat(conn_, h_up_, it.bytes.data(),
                                           static_cast<uint16_t>(it.bytes.size()));
      if (rc == 0) {
        txq_.pop_front();
        continue;
      }
      // Fall back to write-with-response when no-response is unavailable.
      rc = ble_gattc_write_flat(conn_, h_up_, it.bytes.data(),
                                static_cast<uint16_t>(it.bytes.size()), write_cb, nullptr);
      if (rc == 0) {
        txq_.pop_front();
        tx_busy_ = true;
        return true;
      }
      return false;  // transient: retried on the next tick
    }
    uint16_t handle = 0;
    switch (it.ch) {
      case Channel::Ctrl: handle = h_ctrl_; break;
      case Channel::UiState: handle = h_ui_; break;
      case Channel::Chat: handle = h_chat_; break;
      case Channel::Sticker: handle = h_sticker_; break;
      case Channel::Ota: handle = h_ota_; break;
      default: break;
    }
    if (handle == 0) {
      txq_.pop_front();
      continue;
    }
    const size_t chunk = Framer::max_chunk(mtu_);
    const size_t rem = it.bytes.size() - it.off;
    const size_t n = rem < chunk ? rem : chunk;
    if (n == 0) {
      txq_.pop_front();
      continue;
    }
    const int rc = ble_gattc_write_flat(conn_, handle, it.bytes.data() + it.off,
                                        static_cast<uint16_t>(n), write_cb, nullptr);
    if (rc != 0) return false;  // transient: retried on the next tick
    it.off += n;
    tx_busy_ = true;
    if (it.off >= it.bytes.size()) txq_.pop_front();
    return true;
  }
  return true;
}

}  // namespace hgp

#endif  // CONFIG_BT_NIMBLE_ENABLED && (CONFIG_HG_BOARD_XIAOZHI_CUBE_154 || CONFIG_HG_BOARD_ZHENGCHEN_154)
