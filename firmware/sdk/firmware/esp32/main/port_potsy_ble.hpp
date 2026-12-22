// Potsy Link BLE port: NimBLE GATT client (central) for the phone's Potsy
// service (docs/08_ESP32_S3_BLE_SPEC.md §4). The phone is the GATT server and
// advertises 7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01; the device scans, connects,
// negotiates MTU 247, opens LE Secure Connections pairing with a passkey
// (the 6-digit code shown on the screen — Just Works is refused), discovers
// the seven characteristics, subscribes to the phone's notifications and
// then exchanges CTRL / JSON frames and raw Opus packets.
#pragma once

#include "port.hpp"  // first: FreeRTOS ordering

#if CONFIG_BT_NIMBLE_ENABLED && (CONFIG_HG_BOARD_XIAOZHI_CUBE_154 || CONFIG_HG_BOARD_ZHENGCHEN_154)

#include <atomic>
#include <deque>
#include <functional>
#include <string>
#include <vector>

#include "hg/potsy_link.hpp"

namespace hgp {

// One notice from the NimBLE host task to the app thread.
struct PotsyLinkEvent {
  enum Kind : uint8_t {
    kScanMatch,
    kScanDone,
    kConnected,
    kConnectFail,
    kDisconnected,
    kMtu,
    kEncrypted,
    kEncFailed,
    kService,
    kChar,
    kCharDone,
    kCccdDone,
    kWriteDone,
  };
  Kind kind = kScanDone;
  uint16_t conn = 0xffff;
  uint16_t a = 0, b = 0;
  uint8_t addr[6] = {0};
  uint8_t addr_type = 0;
  uint8_t uuid[16] = {0};
};

class PotsyBle {
 public:
  bool begin(hg::Storage& storage);
  // App-thread dial policy: scan, connect, backoff, pairing window expiry.
  void tick(uint32_t now_ms);
  // App-thread handlers for the posted events (called from the dispatch loop).
  void on_link_event(const PotsyLinkEvent& e);
  void on_rx(const uint8_t* data, size_t len);

  // Pairing window (120 s): the passkey numeric form of the 6-digit code is
  // injected into the SMP passkey-entry exchange.
  void open_pairing(uint32_t now_ms, uint32_t passkey, const std::string& code);
  void cancel_pairing();
  // Drop the stored SMP bonds and the live link ("Забыть телефон").
  void forget();
  // The phone sent PAIR_REJECT: erase the SMP bond that the passkey exchange
  // already wrote to NVS and drop the leg, so a retry needs a new passkey.
  void reject_pairing();
  bool pairing_active() const { return pairing_; }
  bool linked() const { return ready_; }
  bool encrypted() const { return encrypted_; }
  bool bonded() const { return bonded_; }
  void set_bonded(bool on) { bonded_ = on; }
  uint16_t mtu() const { return mtu_; }
  uint16_t conn_handle() const { return conn_; }
  uint16_t h_audio_down() const { return h_down_; }
  uint16_t h_ctrl() const { return h_ctrl_; }
  uint16_t h_ui() const { return h_ui_; }
  uint16_t h_chat() const { return h_chat_; }
  uint16_t h_sticker() const { return h_sticker_; }
  uint16_t h_ota() const { return h_ota_; }

  // Send one payload: CTRL/JSON get the [len u16le] frame, audio goes raw.
  bool send(hg::potsy::Channel ch, const uint8_t* payload, size_t len);

  std::function<void()> on_up;                 // encrypted + subscribed
  std::function<void(const char*)> on_down;    // a live link dropped
  std::function<void()> on_bond_lost;          // SMP bond gone (stale/unpaired); App clears its flag
  // Inbound traffic, already deframed: CTRL payload (opcode first), one JSON
  // text per JSON characteristic, one raw Opus packet per AUDIO_DOWNLINK
  // notification.
  std::function<void(const uint8_t*, size_t)> on_ctrl;
  std::function<void(hg::potsy::Channel, std::string_view)> on_json;
  std::function<void(const uint8_t*, size_t)> on_audio;

 private:
  enum class State : uint8_t { Off, Idle, Scanning, Connecting, Up, Ready };
  void start_nimble();
  void start_scan();
  void dial(const uint8_t addr[6], uint8_t addr_type);
  void drop_link(const char* why);
  void session_up();
  void load_bond();
  void save_bond();
  void clear_bond();
  // One CCCD write at a time: ATT allows one outstanding request per link and
  // the NimBLE GATTC proc pool is 4 (six CCCDs never fit).
  void write_next_cccd();
  // Outbound frames are serialized the same way: one write-with-response in
  // flight, chunks of Framer::max_chunk(mtu).
  bool pump_tx();
  void clear_tx() { txq_.clear(); tx_busy_ = false; }
  void handle_stale_bond(const char* why);

  struct TxItem {
    hg::potsy::Channel ch = hg::potsy::Channel::Ctrl;
    std::vector<uint8_t> bytes;  // framed for CTRL/JSON, raw for AUDIO_UPLINK
    size_t off = 0;
  };

  hg::Storage* storage_ = nullptr;
  bool nimble_inited_ = false;
  State state_ = State::Off;
  bool pairing_ = false;
  bool encrypted_ = false;
  bool ready_ = false;
  bool bonded_ = false;
  bool sc_evidence_ = false;
  uint32_t pairing_until_ms_ = 0;
  uint32_t next_dial_ms_ = 0;
  uint32_t deadline_ms_ = 0;
  uint32_t backoff_ = hg::potsy::kBackoffMinMs;
  uint32_t code_num_ = 0;
  std::string code_text_;
  uint16_t conn_ = 0xffff;
  uint16_t mtu_ = 23;
  uint16_t h_up_ = 0, h_down_ = 0, h_ctrl_ = 0, h_ui_ = 0, h_chat_ = 0, h_sticker_ = 0, h_ota_ = 0;
  uint8_t handles_found_ = 0;
  uint8_t subscribed_ = 0;
  uint8_t subscribed_done_ = 0;
  uint8_t cccd_idx_ = 0;
  uint32_t generation_ = 0;
  std::deque<TxItem> txq_;
  bool tx_busy_ = false;
  static constexpr size_t kTxQueueMax = 32;
  hg::potsy::Framer ctrl_fr_{hg::potsy::kCtrlCap};
  hg::potsy::Framer ui_fr_{hg::potsy::kJsonCap};
  hg::potsy::Framer chat_fr_{hg::potsy::kJsonCap};
  hg::potsy::Framer sticker_fr_{hg::potsy::kJsonCap};
  hg::potsy::Framer ota_fr_{hg::potsy::kJsonCap};
};

}  // namespace hgp

#endif
