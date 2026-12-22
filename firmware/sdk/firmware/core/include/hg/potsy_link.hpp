// Potsy Link v1 — BLE protocol between the Potsy firmware and the phone app
// (docs/08_ESP32_S3_BLE_SPEC.md §4). Portable: no NimBLE, no libopus here.
//
// Wire shape:
//   - phone is the GATT server, device is the GATT client (central);
//   - AUDIO_UPLINK / AUDIO_DOWNLINK carry one raw Opus packet per write/notify;
//   - CTRL and every JSON characteristic carry [len u16le][payload];
//   - assembled limits: CTRL 512 B, JSON 2048 B (larger: resync / drop).
#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <string_view>
#include <vector>

namespace hg::potsy {

// ---------------------------------------------------------------------------
// GATT contract (§4.1)

// Canonical (big-endian) service UUID: 7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01
// Characteristics share the same 128-bit base and differ in the last byte:
// 0x02 AUDIO_UPLINK, 0x03 AUDIO_DOWNLINK, 0x04 CTRL_EVENTS, 0x05 UI_STATE,
// 0x06 CHAT_STREAM, 0x07 STICKER_ALERT, 0x08 OTA_CTRL.
constexpr const char* kServiceUuid = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01";
constexpr const char* kAudioUpUuid = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e02";
constexpr const char* kAudioDownUuid = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e03";
constexpr const char* kCtrlUuid = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e04";
constexpr const char* kUiStateUuid = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e05";
constexpr const char* kChatUuid = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e06";
constexpr const char* kStickerUuid = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e07";
constexpr const char* kOtaUuid = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e08";

// Bytes of the 128-bit UUIDs in over-the-air (little-endian) order: reverse of
// the canonical big-endian form above.
constexpr uint8_t kSvcUuidBytes[16] = {0x01, 0x5e, 0x4d, 0x3c, 0x2b, 0x1a, 0x14, 0x9d,
                                       0x2a, 0x4c, 0x7e, 0x5b, 0x20, 0x1c, 0x3a, 0x7f};
constexpr uint8_t kAudioUpUuidBytes[16] = {0x02, 0x5e, 0x4d, 0x3c, 0x2b, 0x1a, 0x14, 0x9d,
                                           0x2a, 0x4c, 0x7e, 0x5b, 0x20, 0x1c, 0x3a, 0x7f};
constexpr uint8_t kAudioDownUuidBytes[16] = {0x03, 0x5e, 0x4d, 0x3c, 0x2b, 0x1a, 0x14, 0x9d,
                                             0x2a, 0x4c, 0x7e, 0x5b, 0x20, 0x1c, 0x3a, 0x7f};
constexpr uint8_t kCtrlUuidBytes[16] = {0x04, 0x5e, 0x4d, 0x3c, 0x2b, 0x1a, 0x14, 0x9d,
                                        0x2a, 0x4c, 0x7e, 0x5b, 0x20, 0x1c, 0x3a, 0x7f};
constexpr uint8_t kUiStateUuidBytes[16] = {0x05, 0x5e, 0x4d, 0x3c, 0x2b, 0x1a, 0x14, 0x9d,
                                           0x2a, 0x4c, 0x7e, 0x5b, 0x20, 0x1c, 0x3a, 0x7f};
constexpr uint8_t kChatUuidBytes[16] = {0x06, 0x5e, 0x4d, 0x3c, 0x2b, 0x1a, 0x14, 0x9d,
                                        0x2a, 0x4c, 0x7e, 0x5b, 0x20, 0x1c, 0x3a, 0x7f};
constexpr uint8_t kStickerUuidBytes[16] = {0x07, 0x5e, 0x4d, 0x3c, 0x2b, 0x1a, 0x14, 0x9d,
                                           0x2a, 0x4c, 0x7e, 0x5b, 0x20, 0x1c, 0x3a, 0x7f};
constexpr uint8_t kOtaUuidBytes[16] = {0x08, 0x5e, 0x4d, 0x3c, 0x2b, 0x1a, 0x14, 0x9d,
                                       0x2a, 0x4c, 0x7e, 0x5b, 0x20, 0x1c, 0x3a, 0x7f};

// Framing limits and the preferred ATT MTU (§4.1, §4).
constexpr size_t kCtrlCap = 512;
constexpr size_t kJsonCap = 2048;
constexpr uint16_t kPreferredMtu = 247;
constexpr uint8_t kAdvertName[] = "Potsy";
constexpr uint32_t kPairWindowMs = 120000;
constexpr uint32_t kBackoffMinMs = 4000;
constexpr uint32_t kBackoffMaxMs = 60000;
constexpr char kFirmwareVersion[] = "0.1.0";

// Characteristics, indexed the way the port and the JSON routing need them.
enum class Channel : uint8_t { AudioUp = 0, AudioDown = 1, Ctrl = 2, UiState = 3, Chat = 4, Sticker = 5, Ota = 6 };

// ---------------------------------------------------------------------------
// CTRL_EVENTS opcodes (§4.2)

enum Opcode : uint8_t {
  kPing = 0x01,       // device -> phone
  kPong = 0x02,       // phone -> device [seq u32]
  kButton = 0x10,     // device -> phone [btn u8][gesture u8][seq u16le]
  kTimeSync = 0x11,   // phone -> device [epoch u32le][tzOffsetMin i16le]
  kCallState = 0x20,  // phone -> device [state][dir][flags][callerLen u16le][caller][summaryLen u16le][summary]
  kCallAction = 0x21, // device -> phone [action u8]
  kPairHello = 0x30,  // device -> phone [deviceId 6B][code 6 ASCII digits]
  kPairAccept = 0x31, // phone -> device [deviceId 6B]
  kPairReject = 0x32, // phone -> device (empty)
  kPttState = 0x40,   // device -> phone [state u8] 0 START, 1 STOP, 2 CANCEL
  kAck = 0x7F,        // both [refOpcode u8][status u8] 0 ok, 1 error
};

// Button ids and gestures (§4.2).
enum ButtonId : uint8_t { kBtnTalk = 0, kBtnUp = 1, kBtnDown = 2 };
enum Gesture : uint8_t { kClick = 0, kDouble = 1, kLong = 2, kHoldStart = 3, kHoldRelease = 4 };

// CALL_STATE fields.
enum CallState : uint8_t { kCallIdle = 0, kCallRinging = 1, kCallActiveAgent = 2, kCallActiveUser = 3, kCallEnded = 4 };
enum CallAction : uint8_t { kActAnswer = 0, kActDecline = 1, kActEnd = 2, kActIntercept = 3, kActSpeaker = 4, kActCallback = 5 };
constexpr uint8_t kCallFlagSpeaker = 0x01;

// PTT_STATE values.
enum PttState : uint8_t { kPttStart = 0, kPttStop = 1, kPttCancel = 2 };

// ACK status.
constexpr uint8_t kAckOk = 0, kAckError = 1;

// Opus framing inside the link (§5).
constexpr uint32_t kOpusRate = 16000;
constexpr uint32_t kOpusFrameMs = 60;
constexpr size_t kOpusFrameSamples = 960;  // 60 ms at 16 kHz
constexpr uint32_t kSpeakerRate = 24000;

// ---------------------------------------------------------------------------
// [len u16le][payload] framing (§4.1)

class Framer {
 public:
  explicit Framer(size_t cap);

  // Largest ATT payload per chunk for a negotiated MTU: MTU-3, capped at the
  // 247-byte MTU the device asks for. The port and send() share this rule.
  static size_t max_chunk(size_t mtu);

  // TX: prefixes the length and slices the stream into chunks of at most
  // max_chunk(mtu) bytes. False when a chunk write refused (the rest stops).
  static bool send(const uint8_t* payload, size_t len, size_t mtu,
                   const std::function<bool(const uint8_t*, size_t)>& write);

  // RX: feeds one notification; when a complete payload has arrived, copies it
  // into `frame` and returns true. Call again with (nullptr, 0) to drain other
  // frames that arrived in the same chunk. A zero length or a length above cap
  // resyncs: everything buffered (including the rest of this notification) is
  // dropped.
  bool feed(const uint8_t* data, size_t len, std::vector<uint8_t>& frame);
  void reset() { acc_.clear(); }
  size_t cap() const { return cap_; }
  size_t dropped() const { return dropped_; }

 private:
  size_t cap_;
  std::vector<uint8_t> acc_;
  size_t dropped_ = 0;
};

// ---------------------------------------------------------------------------
// CTRL payload codecs (§4.2). Each returns the framed *payload* (opcode first).

std::vector<uint8_t> encode_ping();
std::vector<uint8_t> encode_pong(uint32_t seq);
std::vector<uint8_t> encode_button(uint8_t btn, uint8_t gesture, uint16_t seq);
std::vector<uint8_t> encode_call_action(uint8_t action);
std::vector<uint8_t> encode_pair_hello(const uint8_t device_id[6], const char code[6]);
std::vector<uint8_t> encode_ptt_state(uint8_t state);
std::vector<uint8_t> encode_ack(uint8_t ref_op, uint8_t status);

struct TimeSync {
  uint32_t epoch = 0;
  int16_t tz_min = 0;
  bool operator==(const TimeSync& o) const { return epoch == o.epoch && tz_min == o.tz_min; }
};

struct CallStateMsg {
  uint8_t state = kCallIdle;
  uint8_t dir = 0;    // 0 = in, 1 = out
  uint8_t flags = 0;  // bit0: speaker
  std::string caller, summary;
  bool operator==(const CallStateMsg& o) const {
    return state == o.state && dir == o.dir && flags == o.flags && caller == o.caller && summary == o.summary;
  }
};
std::vector<uint8_t> encode_call_state(const CallStateMsg& m);

// One decoded CTRL payload. `op` is always the first byte; `valid` says the
// payload matched the opcode's shape. `error` names the mismatch.
struct CtrlMsg {
  uint8_t op = 0;
  bool valid = false;
  uint32_t seq = 0;
  TimeSync time{};
  CallStateMsg call{};
  uint8_t action = 0;
  uint8_t ptt = 0;
  uint8_t ref_op = 0, ack_status = 0;
  uint8_t device_id[6] = {0};
  std::string code;  // PAIR_HELLO: 6 ASCII digits
  std::string error;
};
CtrlMsg parse_ctrl(const uint8_t* payload, size_t len);

// ---------------------------------------------------------------------------
// JSON schemas (§4.3)

struct UiStateMsg {
  bool valid = false;
  bool has_screen = false;  // "screen" was present; absent = keep the current screen
  std::string screen;       // idle | agent | stickers | call | menu
  std::string avatar;  // idle|listening|thinking|speaking|ambient_rec|call_active|offline_error
  std::string link;    // linked | pairing | offline
  int battery = -1;    // phone battery %, -1 = absent
  bool has_battery = false;
  std::string fw;
  bool has_clock = false;
  uint32_t epoch = 0;
  int16_t tz_min = 0;
  std::string title;
  bool has_subtitle = false;
  std::string subtitle;
  int badge_stickers = 0, badge_unread = 0;
};
bool parse_ui_state(std::string_view text, UiStateMsg& out, std::string* error = nullptr);

enum class ChatKind : uint8_t { User, Delta, Done, Tool, Error };
struct ChatMsg {
  bool valid = false;
  ChatKind kind = ChatKind::User;
  std::string text;     // user/delta/done
  std::string source;   // done: LOCAL | CLOUD
  std::string name;     // tool
  std::string status;   // tool: start | done
  int ms = 0;           // tool done
  std::string message;  // error
};
bool parse_chat_stream(std::string_view text, ChatMsg& out, std::string* error = nullptr);

struct StickerAlertMsg {
  bool valid = false;
  std::string id, type, title, subtitle;
  float confidence = 0.0f;
  std::vector<std::string> actions;
};
bool parse_sticker_alert(std::string_view text, StickerAlertMsg& out, std::string* error = nullptr);

struct OtaMsg {
  bool valid = false;
  std::string cmd;  // info | info_result | reboot | begin | chunk | end | error
  std::string fw, slot, reason;
  bool has_free = false;
  uint64_t free_bytes = 0;
};
bool parse_ota_ctrl(std::string_view text, OtaMsg& out, std::string* error = nullptr);

std::string build_sticker_action(std::string_view id, std::string_view action);
std::string build_chat_user(std::string_view text);
std::string build_ota_info_result(std::string_view fw, std::string_view slot, uint64_t free_bytes);
std::string build_ota_error(std::string_view reason);

// ---------------------------------------------------------------------------
// Device identity and pairing code (§4.4)

// 6-byte device id derived from the eFuse MAC (stable across boots).
void device_id_from_mac(const uint8_t mac[6], uint8_t out[6]);
// 6 ASCII digits (NUL-terminated), e.g. from random bytes.
void make_pair_code(const uint8_t* random, size_t len, uint32_t salt, char out[7]);

// ---------------------------------------------------------------------------
// Button gestures (§3). Time-driven and deterministic: feed press/release and
// call poll() every tick; emitted gestures go to the callback.
//
//   HOLD_START   — 150 ms after the press (TALK only: PTT)
//   HOLD_RELEASE — release after HOLD_START
//   LONG         — 1200 ms held (UP/DOWN, MENU back)
//   CLICK        — release before 400 ms (emitted after the 350 ms double window)
//   DOUBLE       — a second click starting within 350 ms of the first release
struct ButtonEvent {
  uint8_t btn = 0;
  uint8_t gesture = 0;
  uint16_t seq = 0;
  bool operator==(const ButtonEvent& o) const { return btn == o.btn && gesture == o.gesture; }
};

class GestureDetector {
 public:
  static constexpr uint32_t kHoldStartMs = 150;
  static constexpr uint32_t kClickMs = 400;
  static constexpr uint32_t kDoubleMs = 350;
  static constexpr uint32_t kLongMs = 1200;
  static constexpr uint8_t kButtons = 3;

  // Returns true for a gesture the detector emitted; events are also stored in
  // `out` when the callback is not wanted.
  using Sink = std::function<void(const ButtonEvent&)>;

  explicit GestureDetector(Sink sink = {}) : sink_(std::move(sink)) {}
  void press(uint8_t btn, uint32_t now_ms);
  void release(uint8_t btn, uint32_t now_ms);
  void poll(uint32_t now_ms);
  void reset();
  uint16_t next_seq() const { return seq_; }

 private:
  struct Slot {
    bool down = false;
    uint32_t down_at = 0;
    bool hold_sent = false;
    bool long_sent = false;
    bool awaiting_second = false;  // click pending inside the double window
    uint32_t click_at = 0;         // when the pending click was released
    bool pending_second_ = false;  // this press is the second half of a double
  };
  void emit(uint8_t btn, uint8_t gesture);
  Slot slots_[kButtons];
  Sink sink_;
  uint16_t seq_ = 0;
};

}  // namespace hg::potsy
