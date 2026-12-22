// Potsy Link v1: framing, CTRL codecs, JSON schemas, pairing helpers and the
// button gesture detector (docs/08_ESP32_S3_BLE_SPEC.md §3–§4).
#include "hg/potsy_link.hpp"

#include <algorithm>
#include <cstdio>
#include <cstring>

#include "hg/json.hpp"

namespace hg::potsy {
namespace {

void put_u16(std::vector<uint8_t>& out, uint16_t v) {
  out.push_back(static_cast<uint8_t>(v & 0xff));
  out.push_back(static_cast<uint8_t>(v >> 8));
}
void put_u32(std::vector<uint8_t>& out, uint32_t v) {
  out.push_back(static_cast<uint8_t>(v & 0xff));
  out.push_back(static_cast<uint8_t>((v >> 8) & 0xff));
  out.push_back(static_cast<uint8_t>((v >> 16) & 0xff));
  out.push_back(static_cast<uint8_t>((v >> 24) & 0xff));
}
uint16_t get_u16(const uint8_t* p) { return static_cast<uint16_t>(p[0] | (p[1] << 8)); }
uint32_t get_u32(const uint8_t* p) {
  return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
         (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
}

std::string field_str(const json::Value& v, std::string_view key, std::string_view fallback = {}) {
  const json::Value& f = v[key];
  return f.is_string() ? f.as_string() : std::string(fallback);
}

}  // namespace

// ---------------------------------------------------------------------------
// Framing

Framer::Framer(size_t cap) : cap_(cap) {}

size_t Framer::max_chunk(size_t mtu) {
  size_t chunk = mtu > 3 ? mtu - 3 : 20;
  return chunk > 247 ? 247 : chunk;
}

bool Framer::send(const uint8_t* payload, size_t len, size_t mtu,
                  const std::function<bool(const uint8_t*, size_t)>& write) {
  const size_t chunk = max_chunk(mtu);
  const uint8_t head[2] = {static_cast<uint8_t>(len & 0xff), static_cast<uint8_t>((len >> 8) & 0xff)};
  const size_t total = 2 + len;
  size_t off = 0;
  while (off < total) {
    uint8_t piece[247];
    size_t take = 0;
    while (take < chunk && off + take < total) {
      const size_t src = off + take;
      piece[take] = src < 2 ? head[src] : payload[src - 2];
      ++take;
    }
    if (!write(piece, take)) return false;
    off += take;
  }
  return true;
}

bool Framer::feed(const uint8_t* data, size_t len, std::vector<uint8_t>& frame) {
  if (data && len) acc_.insert(acc_.end(), data, data + len);
  for (;;) {
    if (acc_.size() < 2) return false;
    const uint16_t want = static_cast<uint16_t>(acc_[0] | (acc_[1] << 8));
    if (want == 0 || want > cap_) {
      // Zero, oversized or corrupt length: drop everything buffered and
      // resync (the phone's StreamDecoder shifts a byte; both sides treat the
      // frame as lost and accept the next frame boundary).
      acc_.clear();
      ++dropped_;
      return false;
    }
    if (acc_.size() < static_cast<size_t>(2) + want) return false;
    frame.assign(acc_.begin() + 2, acc_.begin() + 2 + want);
    acc_.erase(acc_.begin(), acc_.begin() + 2 + want);
    return true;
  }
}

// ---------------------------------------------------------------------------
// CTRL codecs

std::vector<uint8_t> encode_ping() { return {kPing}; }

std::vector<uint8_t> encode_pong(uint32_t seq) {
  std::vector<uint8_t> out{kPong};
  put_u32(out, seq);
  return out;
}

std::vector<uint8_t> encode_button(uint8_t btn, uint8_t gesture, uint16_t seq) {
  std::vector<uint8_t> out{kButton, btn, gesture};
  put_u16(out, seq);
  return out;
}

std::vector<uint8_t> encode_call_action(uint8_t action) { return {kCallAction, action}; }

std::vector<uint8_t> encode_pair_hello(const uint8_t device_id[6], const char code[6]) {
  std::vector<uint8_t> out{kPairHello};
  out.insert(out.end(), device_id, device_id + 6);
  out.insert(out.end(), reinterpret_cast<const uint8_t*>(code), reinterpret_cast<const uint8_t*>(code) + 6);
  return out;
}

std::vector<uint8_t> encode_ptt_state(uint8_t state) { return {kPttState, state}; }

std::vector<uint8_t> encode_ack(uint8_t ref_op, uint8_t status) { return {kAck, ref_op, status}; }

std::vector<uint8_t> encode_call_state(const CallStateMsg& m) {
  std::vector<uint8_t> out{kCallState, m.state, m.dir, m.flags};
  put_u16(out, static_cast<uint16_t>(m.caller.size()));
  out.insert(out.end(), m.caller.begin(), m.caller.end());
  put_u16(out, static_cast<uint16_t>(m.summary.size()));
  out.insert(out.end(), m.summary.begin(), m.summary.end());
  return out;
}

CtrlMsg parse_ctrl(const uint8_t* p, size_t len) {
  CtrlMsg m;
  if (!p || len < 1) {
    m.error = "empty ctrl payload";
    return m;
  }
  m.op = p[0];
  const size_t n = len - 1;
  const uint8_t* a = p + 1;
  auto bad = [&m](const char* why) {
    m.valid = false;
    m.error = why;
    return m;
  };
  switch (m.op) {
    case kPing:
    case kPairReject:
      if (n != 0) return bad("trailing bytes");
      m.valid = true;
      return m;
    case kPong:
      if (n != 4) return bad("PONG needs 4 args");
      m.seq = get_u32(a);
      m.valid = true;
      return m;
    case kButton:
      if (n != 4) return bad("BUTTON needs 4 args");
      m.seq = get_u16(a + 2);
      m.valid = true;
      return m;
    case kTimeSync:
      if (n != 6) return bad("TIME_SYNC needs 6 args");
      m.time.epoch = get_u32(a);
      m.time.tz_min = static_cast<int16_t>(get_u16(a + 4));
      m.valid = true;
      return m;
    case kCallState: {
      if (n < 7) return bad("CALL_STATE too short");
      m.call.state = a[0];
      m.call.dir = a[1];
      m.call.flags = a[2];
      if (m.call.state > kCallEnded) return bad("CALL_STATE state out of range");
      if (m.call.dir > 1) return bad("CALL_STATE dir out of range");
      size_t off = 3;
      const uint16_t clen = get_u16(a + off);
      off += 2;
      if (off + clen + 2 > n) return bad("CALL_STATE caller overflows");
      m.call.caller.assign(reinterpret_cast<const char*>(a + off), clen);
      off += clen;
      const uint16_t slen = get_u16(a + off);
      off += 2;
      if (off + slen > n) return bad("CALL_STATE summary overflows");
      m.call.summary.assign(reinterpret_cast<const char*>(a + off), slen);
      off += slen;
      if (off != n) return bad("CALL_STATE trailing bytes");
      m.valid = true;
      return m;
    }
    case kCallAction:
      if (n != 1) return bad("CALL_ACTION needs 1 arg");
      m.action = a[0];
      if (m.action > kActCallback) return bad("CALL_ACTION action out of range");
      m.valid = true;
      return m;
    case kPairHello:
      if (n != 12) return bad("PAIR_HELLO needs 12 args");
      memcpy(m.device_id, a, 6);
      m.code.assign(reinterpret_cast<const char*>(a + 6), 6);
      for (char c : m.code)
        if (c < '0' || c > '9') return bad("PAIR_HELLO code is not 6 digits");
      m.valid = true;
      return m;
    case kPairAccept:
      if (n != 6) return bad("PAIR_ACCEPT needs deviceId");
      memcpy(m.device_id, a, 6);
      m.valid = true;
      return m;
    case kPttState:
      if (n != 1) return bad("PTT_STATE needs 1 arg");
      m.ptt = a[0];
      if (m.ptt > kPttCancel) return bad("PTT_STATE state out of range");
      m.valid = true;
      return m;
    case kAck:
      if (n != 2) return bad("ACK needs 2 args");
      m.ref_op = a[0];
      m.ack_status = a[1];
      m.valid = true;
      return m;
    default:
      return bad("unknown opcode");
  }
}

// ---------------------------------------------------------------------------
// JSON schemas

bool parse_ui_state(std::string_view text, UiStateMsg& out, std::string* error) {
  out = UiStateMsg{};
  json::Value v;
  if (!json::parse(text, v, error) || !v.is_object()) return false;
  const json::Value& scr = v["screen"];
  if (scr.is_string()) {
    out.screen = scr.as_string();
    out.has_screen = true;
  }
  out.avatar = field_str(v, "avatar", "idle");
  out.link = field_str(v, "link", "linked");
  const json::Value& bat = v["battery"];
  if (bat.is_number()) {
    out.battery = static_cast<int>(bat.as_int(-1));
    out.has_battery = true;
  }
  out.fw = field_str(v, "fw");
  const json::Value& clock = v["clock"];
  if (clock.is_object() && clock["epoch"].is_number()) {
    out.has_clock = true;
    out.epoch = static_cast<uint32_t>(clock["epoch"].as_int(0));
    out.tz_min = static_cast<int16_t>(clock["tzMin"].as_int(0));
  }
  out.title = field_str(v, "title");
  const json::Value& sub = v["subtitle"];
  if (sub.is_string()) {
    out.has_subtitle = true;
    out.subtitle = sub.as_string();
  } else if (sub.is_null()) {
    out.has_subtitle = true;
  }
  const json::Value& badge = v["badge"];
  if (badge.is_object()) {
    out.badge_stickers = static_cast<int>(badge["stickers"].as_int(0));
    out.badge_unread = static_cast<int>(badge["unread"].as_int(0));
  }
  out.valid = true;
  return true;
}

bool parse_chat_stream(std::string_view text, ChatMsg& out, std::string* error) {
  out = ChatMsg{};
  json::Value v;
  if (!json::parse(text, v, error) || !v.is_object()) return false;
  const std::string t = field_str(v, "t");
  if (t == "user") {
    out.kind = ChatKind::User;
    out.text = field_str(v, "text");
  } else if (t == "delta") {
    out.kind = ChatKind::Delta;
    out.text = field_str(v, "text");
  } else if (t == "done") {
    out.kind = ChatKind::Done;
    out.text = field_str(v, "text");
    out.source = field_str(v, "source");
  } else if (t == "tool") {
    out.kind = ChatKind::Tool;
    out.name = field_str(v, "name");
    out.status = field_str(v, "status", "start");
    out.ms = static_cast<int>(v["ms"].as_int(0));
  } else if (t == "error") {
    out.kind = ChatKind::Error;
    out.message = field_str(v, "message");
  } else {
    if (error) *error = "unknown chat t";
    return false;
  }
  out.valid = true;
  return true;
}

bool parse_sticker_alert(std::string_view text, StickerAlertMsg& out, std::string* error) {
  out = StickerAlertMsg{};
  json::Value v;
  if (!json::parse(text, v, error) || !v.is_object()) return false;
  out.id = field_str(v, "id");
  out.type = field_str(v, "type");
  out.title = field_str(v, "title");
  out.subtitle = field_str(v, "subtitle");
  out.confidence = static_cast<float>(v["confidence"].as_number(0.0));
  const json::Value& actions = v["actions"];
  if (actions.is_array()) {
    for (const auto& a : actions.elements())
      if (a.is_string()) out.actions.push_back(a.as_string());
  }
  out.valid = true;
  return true;
}

bool parse_ota_ctrl(std::string_view text, OtaMsg& out, std::string* error) {
  out = OtaMsg{};
  json::Value v;
  if (!json::parse(text, v, error) || !v.is_object()) return false;
  out.cmd = field_str(v, "cmd");
  if (out.cmd.empty()) {
    if (error) *error = "missing cmd";
    return false;
  }
  out.fw = field_str(v, "fw");
  out.slot = field_str(v, "slot");
  out.reason = field_str(v, "reason");
  if (v["free"].is_number()) {
    out.has_free = true;
    out.free_bytes = static_cast<uint64_t>(v["free"].as_int(0));
  }
  out.valid = true;
  return true;
}

std::string build_sticker_action(std::string_view id, std::string_view action) {
  json::Value v = json::Value::object();
  v.set("id", std::string(id)).set("action", std::string(action));
  return v.dump();
}

std::string build_chat_user(std::string_view text) {
  json::Value v = json::Value::object();
  v.set("t", "user").set("text", std::string(text));
  return v.dump();
}

std::string build_ota_info_result(std::string_view fw, std::string_view slot, uint64_t free_bytes) {
  json::Value v = json::Value::object();
  v.set("cmd", "info_result")
      .set("fw", std::string(fw))
      .set("slot", std::string(slot))
      .set("free", static_cast<unsigned long long>(free_bytes));
  return v.dump();
}

std::string build_ota_error(std::string_view reason) {
  json::Value v = json::Value::object();
  v.set("cmd", "error").set("reason", std::string(reason));
  return v.dump();
}

// ---------------------------------------------------------------------------
// Identity and pairing code

void device_id_from_mac(const uint8_t mac[6], uint8_t out[6]) {
  // Fold the vendor OUI into the last bytes so two modules of the same batch
  // still differ, and keep all six bytes stable across boots.
  for (int i = 0; i < 6; ++i) out[i] = mac[i];
  out[0] ^= mac[3];
  out[1] ^= mac[4];
  out[2] ^= mac[5];
}

void make_pair_code(const uint8_t* random, size_t len, uint32_t salt, char out[7]) {
  uint32_t h = 2166136261u ^ salt;
  for (size_t i = 0; i < len; ++i) {
    h ^= random[i];
    h *= 16777619u;
  }
  h ^= h >> 13;
  h *= 0x5bd1e995u;
  h ^= h >> 15;
  const uint32_t code = h % 1000000u;
  snprintf(out, 7, "%06u", static_cast<unsigned>(code));
}

// ---------------------------------------------------------------------------
// Button gestures

void GestureDetector::emit(uint8_t btn, uint8_t gesture) {
  ButtonEvent ev{static_cast<uint8_t>(btn & 0x1f), gesture, seq_++};
  if (sink_) sink_(ev);
}

void GestureDetector::reset() {
  for (auto& s : slots_) s = Slot{};
  seq_ = 0;
}

void GestureDetector::press(uint8_t btn, uint32_t now) {
  if (btn >= kButtons) return;
  Slot& s = slots_[btn];
  if (s.awaiting_second) {
    // A second press inside the double window: this click pair is a DOUBLE.
    if (now - s.click_at <= kDoubleMs && !s.down) {
      s.awaiting_second = false;
      s.down = true;
      s.down_at = now;
      s.hold_sent = false;
      s.long_sent = false;
      s.pending_second_ = true;
      return;
    }
    // Window already passed but poll() was late: flush the single click.
    emit(btn, kClick);
    s.awaiting_second = false;
  }
  if (s.down) return;  // duplicate press without release: ignore
  s.down = true;
  s.down_at = now;
  s.hold_sent = false;
  s.long_sent = false;
  s.pending_second_ = false;
}

void GestureDetector::release(uint8_t btn, uint32_t now) {
  if (btn >= kButtons) return;
  Slot& s = slots_[btn];
  if (!s.down) return;
  s.down = false;
  const uint32_t held = now - s.down_at;
  if (s.hold_sent) {
    s.hold_sent = false;
    s.pending_second_ = false;
    emit(btn, kHoldRelease);
    return;
  }
  if (s.long_sent) {
    s.long_sent = false;
    s.pending_second_ = false;
    return;
  }
  if (held < kClickMs) {
    if (s.pending_second_) {
      s.pending_second_ = false;
      emit(btn, kDouble);
      return;
    }
    s.awaiting_second = true;
    s.click_at = now;
    return;
  }
  s.pending_second_ = false;
  // 400..1199 ms on a non-TALK button is neither a click nor a long press; the
  // 1200 ms threshold already emitted LONG while it was held.
}

void GestureDetector::poll(uint32_t now) {
  for (uint8_t b = 0; b < kButtons; ++b) {
    Slot& s = slots_[b];
    if (s.down) {
      const uint32_t held = now - s.down_at;
      if (b == kBtnTalk && !s.hold_sent && held >= kHoldStartMs) {
        s.hold_sent = true;
        s.pending_second_ = false;
        emit(b, kHoldStart);
      }
      if (!s.long_sent && held >= kLongMs) {
        s.long_sent = true;
        s.pending_second_ = false;
        emit(b, kLong);
      }
    } else if (s.awaiting_second && now - s.click_at >= kDoubleMs) {
      s.awaiting_second = false;
      emit(b, kClick);
    }
  }
}

}  // namespace hg::potsy
