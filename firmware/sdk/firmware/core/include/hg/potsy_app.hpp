// Potsy Link device application: screens, button model, link state machine.
//
// Portable (no NimBLE, no libopus, no ESP-IDF): the port feeds raw button
// presses, assembled CTRL/JSON payloads and link events; the App answers with
// outbound messages and a rendered 240x240 canvas. Host tests drive the whole
// button table and protocol from here (docs/08_ESP32_S3_BLE_SPEC.md §3–§4).
#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <string_view>
#include <vector>

#include "hg/canvas.hpp"
#include "hg/hal.hpp"
#include "hg/json.hpp"
#include "hg/potsy_link.hpp"

namespace hg::potsy {

enum class Screen : uint8_t { Idle, Agent, Stickers, Call, Menu };
enum class LinkState : uint8_t { Offline, Pairing, Linked };
enum class Avatar : uint8_t {
  Idle,
  Listening,
  Thinking,
  Speaking,
  AmbientRec,
  CallActive,
  OfflineError,
};
enum class CallPhase : uint8_t { None, Ringing, Active, Ended };

// Outbound message: payload (raw bytes, no [len] frame) for one characteristic.
// JSON payloads are UTF-8 text; CTRL payloads start with the opcode.
struct OutMsg {
  Channel channel = Channel::Ctrl;
  std::vector<uint8_t> data;
};

struct Settings {
  uint8_t brightness = 3;  // 1..5
  uint8_t volume = 3;      // 0..5
  uint8_t lang = 0;        // 0 = EN, 1 = RU
  uint8_t screen_timeout_s = 30;
  bool load(hg::Storage& s);
  bool save(hg::Storage& s) const;
  void reset();
  // Percent passed to Display::set_backlight.
  uint8_t backlight_percent() const;
  // Percent passed to the speaker (0..100).
  uint8_t speaker_percent() const { return static_cast<uint8_t>(volume * 20); }
};

struct ChatEntry {
  enum class Kind : uint8_t { User, Agent, Tool, Error };
  Kind kind = Kind::User;
  std::string text;
  std::string source;  // done: LOCAL | CLOUD
  std::string name;    // tool
  bool tool_done = false;
  int tool_ms = 0;
};

struct Sticker {
  std::string id, type, title, subtitle;
  float confidence = 0.0f;
  std::vector<std::string> actions;
};

struct CallInfo {
  CallPhase phase = CallPhase::None;
  uint8_t state = kCallIdle;
  uint8_t dir = 0;
  uint8_t flags = 0;
  std::string caller, summary;
  uint32_t started_ms = 0;
  uint32_t ended_ms = 0;
  uint32_t duration_ms = 0;
  std::vector<std::string> transcript;  // last few lines, newest last
};

struct DeviceStatus {
  std::string board;
  std::string mac;       // "AA:BB:CC:DD:EE:FF"
  uint32_t free_heap = 0;
  int battery_pct = -1;  // device battery, -1 unknown
  int battery_mv = -1;
  bool charging = false;
  uint16_t mtu = 23;
  uint32_t rx_frames = 0;
  uint32_t tx_frames = 0;
};

class App {
 public:
  using Mascot = std::function<void(Canvas&, int cx, int top_y, int avail_h, uint32_t now_ms, bool talking,
                                   bool listening)>;

  App();

  // --- Boot / identity -----------------------------------------------------
  void attach_storage(hg::Storage* s);
  Storage* storage() const { return storage_; }
  void set_device_id(const uint8_t id[6]);
  const uint8_t* device_id() const { return device_id_; }
  void set_random(std::function<void(uint8_t*, size_t)> rng);
  void set_mascot(Mascot m) { mascot_ = std::move(m); }
  void set_device_status(const DeviceStatus& st) { status_ = st; }
  DeviceStatus& device_status() { return status_; }
  void set_ota_info(uint32_t free_bytes, std::string slot = "ota_0") {
    ota_free_bytes_ = free_bytes;
    ota_slot_ = std::move(slot);
    has_ota_info_ = true;
  }
  // The port restarts the chip for OTA_CTRL {"cmd":"reboot"}.
  std::function<void()> on_reboot;
  // The port drops the BLE bond (menu "Забыть телефон" / stale bond).
  std::function<void()> on_forget_bond;
  // The phone sent PAIR_REJECT after the SMP bond was already stored: the
  // port must erase the local SMP record so a retry needs a fresh passkey.
  std::function<void()> on_pair_reject;
  // Short local chirp on an incoming call or sticker (docs/08 §4.3).
  std::function<void()> on_alert;

  Settings& settings() { return settings_; }
  const Settings& settings() const { return settings_; }

  // --- Time ----------------------------------------------------------------
  void tick(uint32_t now_ms);
  void set_time(uint32_t epoch_sec, int16_t tz_min);
  bool has_time() const { return has_epoch_; }
  uint32_t now_epoch() const;
  uint32_t now_ms() const { return now_ms_; }

  // --- Link events (from the BLE port, app thread) --------------------------
  // SC-encrypted and subscribed. `bonded` is what the port / storage knows.
  void on_link_up(bool bonded);
  void on_link_down(std::string_view why);
  // One assembled CTRL payload (opcode first).
  void on_ctrl(const uint8_t* payload, size_t len);
  // One assembled JSON payload for a JSON characteristic.
  void on_json(Channel ch, std::string_view text);
  // One whole Opus packet arrived on AUDIO_DOWNLINK (already routed to the
  // speaker by the port); keeps the "speaking" state alive for the UI.
  void on_audio_down(const uint8_t* packet, size_t len);

  LinkState link() const { return link_; }
  bool bonded() const { return bonded_; }
  void set_bonded(bool on);
  // Open the 120 s pairing window: generates the 6-digit code, scans and
  // shows the code on screen. Returns the code (never empty).
  const std::string& begin_pairing(uint32_t now_ms);
  void cancel_pairing();
  bool pairing_active() const { return pairing_; }
  int pair_seconds_left() const;
  const std::string& pair_code() const { return pair_code_; }
  void forget_phone();

  // --- Input ----------------------------------------------------------------
  // Raw button edges from the port (0=TALK, 1=UP, 2=DOWN). Timestamp in ms.
  void on_key(uint8_t btn, bool down, uint32_t now_ms);
  // Direct gesture injection (tests / port can drive either path).
  void on_gesture(uint8_t btn, uint8_t gesture, uint32_t now_ms);

  // --- State getters --------------------------------------------------------
  Screen screen() const { return screen_; }
  Avatar avatar() const { return avatar_; }
  bool ptt_active() const { return ptt_active_; }
  // One owner of the microphone: an active PTT hold, and never while muted.
  bool mic_wanted() const { return ptt_active_ && !muted_; }
  bool call_talk() const { return ptt_active_ && call_.phase == CallPhase::Active; }
  bool muted() const { return muted_; }
  bool mic_muted() const { return muted_; }
  const CallInfo& call() const { return call_; }
  const std::vector<ChatEntry>& chat() const { return chat_; }
  const std::vector<Sticker>& stickers() const { return stickers_; }
  size_t sticker_index() const { return sticker_index_; }
  const std::string& toast() const { return toast_; }
  bool toast_active() const { return now_ms_ < toast_until_ms_; }
  uint8_t menu_index() const { return menu_index_; }
  bool in_about() const { return about_; }
  bool screen_on() const;
  uint8_t backlight_percent() const;  // 0 when the display is asleep
  bool dirty() const { return dirty_; }
  void wake_display();

  // --- Outbound -------------------------------------------------------------
  const std::vector<OutMsg>& out() const { return out_; }
  // Port takes the queue after sending; frames the JSON payloads by channel.
  std::vector<OutMsg> take_out();
  // Called by the port once it actually wrote the frame (link stats).
  void note_tx() { ++tx_count_; }
  void note_rx() { ++rx_count_; }
  uint32_t tx_count() const { return tx_count_; }
  uint32_t rx_count() const { return rx_count_; }

  // --- Rendering ------------------------------------------------------------
  void render(Canvas& c, uint32_t now_ms);

  // English/Russian text helper (lang).
  const char* tr(const char* en, const char* ru) const { return settings_.lang ? ru : en; }

 private:
  void dispatch_gesture(const ButtonEvent& ev, uint32_t now);
  void ptt_start(uint32_t now);
  void ptt_stop(uint32_t now);
  void set_screen(Screen s);
  void next_screen(int dir);
  void show_toast(std::string text, uint32_t now, uint32_t ms = 1600);
  void send_ctrl(const std::vector<uint8_t>& payload);
  void send_json(Channel ch, std::string text);
  void send_json_value(Channel ch, const json::Value& v);
  void handle_ctrl_msg(const CtrlMsg& m, uint32_t now);
  void handle_ui_state(std::string_view text);
  void handle_chat(std::string_view text);
  void handle_sticker(std::string_view text);
  void handle_ota(std::string_view text, uint32_t now);
  void menu_select(uint32_t now);
  void menu_adjust(int dir);
  void apply_avatar_auto();
  void seed_demo();
  void clear_demo();
  void add_transcript(const std::string& line);

  // rendering helpers
  void draw_status_bar(Canvas& c, uint32_t now);
  void draw_hints(Canvas& c, const char* line);
  void draw_idle(Canvas& c, uint32_t now);
  void draw_agent(Canvas& c, uint32_t now);
  void draw_stickers(Canvas& c, uint32_t now);
  void draw_call(Canvas& c, uint32_t now);
  void draw_menu(Canvas& c, uint32_t now);
  void draw_pair_overlay(Canvas& c, uint32_t now);
  void draw_toast(Canvas& c);
  void draw_offline_badge(Canvas& c);
  void draw_battery_icon(Canvas& c, int x, int y, int pct);

  Storage* storage_ = nullptr;
  Settings settings_;
  uint8_t device_id_[6] = {0};
  Mascot mascot_;
  DeviceStatus status_;
  std::function<void(uint8_t*, size_t)> rng_;
  bool has_rng_ = false;

  // clock
  uint32_t now_ms_ = 0;
  uint32_t last_input_ms_ = 0;
  bool has_epoch_ = false;
  uint32_t epoch_base_ = 0;
  uint32_t epoch_base_ms_ = 0;
  int16_t tz_min_ = 0;

  // link
  LinkState link_ = LinkState::Offline;
  bool bonded_ = false;
  bool pairing_ = false;
  uint32_t pairing_deadline_ms_ = 0;
  std::string pair_code_;
  uint32_t ping_seq_ = 0;
  bool ping_pending_ = false;
  uint32_t ping_sent_ms_ = 0;
  uint32_t tx_count_ = 0, rx_count_ = 0;

  // UI state from the phone
  Screen screen_ = Screen::Idle;
  Avatar avatar_ = Avatar::Idle;
  std::string avatar_phone_;  // avatar string from UI_STATE
  std::string title_, subtitle_;
  int phone_battery_ = -1;
  int badge_stickers_ = 0, badge_unread_ = 0;
  uint32_t speaking_until_ms_ = 0;
  uint32_t thinking_until_ms_ = 0;
  uint32_t offline_err_until_ms_ = 0;
  uint32_t last_clock_min_ = UINT32_MAX;

  // screens data
  std::vector<ChatEntry> chat_;
  size_t chat_scroll_ = 0;
  bool chat_demo_ = true;
  std::string delta_acc_;

  std::vector<Sticker> stickers_;
  size_t sticker_index_ = 0;
  bool sticker_demo_ = true;

  CallInfo call_{};
  std::string delta_call_acc_;

  // menu
  static constexpr uint8_t kMenuItems = 6;
  uint8_t menu_index_ = 0;
  bool about_ = false;

  // input
  GestureDetector gestures_;
  bool ptt_active_ = false;
  bool muted_ = false;
  uint16_t button_seq_ = 0;

  // high-level status
  std::string toast_;
  uint32_t toast_until_ms_ = 0;

  // OTA
  bool has_ota_info_ = false;
  uint32_t ota_free_bytes_ = 0;
  std::string ota_slot_ = "ota_0";

  std::vector<OutMsg> out_;
  bool dirty_ = true;
};

}  // namespace hg::potsy
