// Potsy Link device application implementation (docs/08_ESP32_S3_BLE_SPEC.md).
#include "hg/potsy_app.hpp"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>

#include "hg/font.hpp"

namespace hg::potsy {
namespace {

using hg::json::Value;

constexpr uint16_t kBg = rgb565(4, 5, 10);            // #04050A VoidBlack
constexpr uint16_t kSurface = rgb565(11, 13, 22);     // #0B0D16
constexpr uint16_t kElevated = rgb565(17, 20, 36);    // #111424
constexpr uint16_t kCyan = rgb565(54, 245, 255);      // #36F5FF NeonCyan
constexpr uint16_t kViolet = rgb565(157, 107, 255);   // #9D6BFF NeonViolet
constexpr uint16_t kMagenta = rgb565(255, 63, 158);   // #FF3F9E NeonPulseMagenta
constexpr uint16_t kMint = rgb565(45, 255, 178);      // #2DFFB2 NeonMint
constexpr uint16_t kAmber = rgb565(255, 188, 66);     // #FFBC42 NeonAmber
constexpr uint16_t kText = rgb565(242, 246, 255);     // #F2F6FF TextPrimary
constexpr uint16_t kDim = rgb565(122, 132, 156);
constexpr uint16_t kDanger = rgb565(255, 90, 110);    // #FF5A6E

constexpr int kW = 240;
constexpr int kH = 240;
constexpr int kStatusH = 22;
constexpr int kHintY = 220;

uint16_t accent_for_sticker(const std::string& type) {
  if (type == "TASK") return kCyan;
  if (type == "CALENDAR") return kViolet;
  if (type == "NOTE") return kMint;
  if (type == "CONTACT") return kAmber;
  if (type == "PROMISE" || type == "CALL_DRAFT") return kMagenta;
  if (type == "QUOTE") return kCyan;
  return kCyan;
}

const char* weekday_name(int wd, bool ru) {
  static const char* en[] = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
  static const char* ruw[] = {"Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб"};
  wd = ((wd % 7) + 7) % 7;
  return ru ? ruw[wd] : en[wd];
}

const char* month_name(int m, bool ru) {
  static const char* en[] = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
                             "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
  static const char* rm[] = {"янв", "фев", "мар", "апр", "май", "июн",
                             "июл", "авг", "сен", "окт", "ноя", "дек"};
  if (m < 1) m = 1;
  if (m > 12) m = 12;
  return ru ? rm[m - 1] : en[m - 1];
}

// Howard Hinnant's civil_from_days: days since 1970-01-01 -> y/m/d.
void civil_from_days(int64_t z, int& y, int& m, int& d) {
  z += 719468;
  const int64_t era = (z >= 0 ? z : z - 146096) / 146097;
  const unsigned doe = static_cast<unsigned>(z - era * 146097);
  const unsigned yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
  const int64_t yr = static_cast<int64_t>(yoe) + era * 400;
  const unsigned doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
  const unsigned mp = (5 * doy + 2) / 153;
  d = static_cast<int>(doy - (153 * mp + 2) / 5 + 1);
  m = static_cast<int>(mp < 10 ? mp + 3 : mp - 9);
  y = static_cast<int>(yr + (m <= 2));
}

void draw_centered(Canvas& c, int y, std::string_view s, int scale, uint16_t color) {
  const int w = Canvas::text_width(s, scale);
  c.text((kW - w) / 2, y, s, scale, color);
}

std::string clip_cols(std::string_view s, int cols) {
  if (cols < 2) cols = 2;
  if (static_cast<int>(font::length(s)) <= cols) return std::string(s);
  const size_t n = font::prefix(s, cols - 1);
  return std::string(s.substr(0, n)) + "..";
}

std::string fmt_clock(uint32_t epoch_sec, int16_t tz_min, bool* ok = nullptr) {
  int64_t local = static_cast<int64_t>(epoch_sec) + static_cast<int64_t>(tz_min) * 60;
  int64_t days = local / 86400;
  int64_t sod = local % 86400;
  if (sod < 0) {
    sod += 86400;
    --days;
  }
  (void)days;
  if (ok) *ok = true;
  char buf[8];
  snprintf(buf, sizeof(buf), "%02d:%02d", static_cast<int>(sod / 3600), static_cast<int>((sod / 60) % 60));
  return buf;
}

std::string fmt_date(uint32_t epoch_sec, int16_t tz_min, bool ru) {
  int64_t local = static_cast<int64_t>(epoch_sec) + static_cast<int64_t>(tz_min) * 60;
  int64_t days = local / 86400;
  if (local % 86400 < 0) --days;
  int y = 1970, m = 1, d = 1;
  civil_from_days(days, y, m, d);
  int wd = static_cast<int>((days % 7 + 11) % 7);  // 1970-01-01 was Thursday (4)
  char buf[56];
  if (ru)
    snprintf(buf, sizeof(buf), "%s, %d %s", weekday_name(wd, true), d, month_name(m, true));
  else
    snprintf(buf, sizeof(buf), "%s, %d %s %d", weekday_name(wd, false), d, month_name(m, false), y);
  return buf;
}

}  // namespace

// ---------------------------------------------------------------------------
// Settings

bool Settings::load(Storage& s) {
  auto getu = [&s](const char* key, int fallback) {
    const auto v = s.get(key);
    if (!v || v->empty()) return fallback;
    return std::atoi(v->c_str());
  };
  brightness = static_cast<uint8_t>(std::clamp(getu("potsy_br", brightness), 1, 5));
  volume = static_cast<uint8_t>(std::clamp(getu("potsy_vol", volume), 0, 5));
  lang = static_cast<uint8_t>(std::clamp(getu("potsy_lang", lang), 0, 1));
  screen_timeout_s = static_cast<uint8_t>(std::clamp(getu("potsy_toff", screen_timeout_s), 5, 120));
  return true;
}

bool Settings::save(Storage& s) const {
  bool ok = true;
  ok &= s.set("potsy_br", std::to_string(brightness));
  ok &= s.set("potsy_vol", std::to_string(volume));
  ok &= s.set("potsy_lang", std::to_string(lang));
  ok &= s.set("potsy_toff", std::to_string(screen_timeout_s));
  return ok;
}

void Settings::reset() {
  brightness = 3;
  volume = 3;
  lang = 0;
  screen_timeout_s = 30;
}

uint8_t Settings::backlight_percent() const {
  static const uint8_t kLevels[5] = {30, 50, 70, 85, 100};
  return kLevels[std::clamp<int>(brightness, 1, 5) - 1];
}

// ---------------------------------------------------------------------------
// App: lifecycle

App::App() : gestures_([this](const ButtonEvent& ev) { dispatch_gesture(ev, now_ms_); }) { seed_demo(); }

void App::attach_storage(Storage* s) {
  storage_ = s;
  if (!s) return;
  settings_.load(*s);
  const auto b = s->get("potsy_bonded");
  bonded_ = b && *b == "1";
  // Re-seed the offline demo in the stored language (the constructor ran in EN).
  seed_demo();
}

void App::set_device_id(const uint8_t id[6]) { memcpy(device_id_, id, 6); }

void App::set_random(std::function<void(uint8_t*, size_t)> rng) {
  rng_ = std::move(rng);
  has_rng_ = true;
}

void App::set_bonded(bool on) {
  bonded_ = on;
  if (storage_) storage_->set("potsy_bonded", on ? "1" : "0");
}

void App::forget_phone() {
  const bool was_pairing = pairing_;
  pairing_ = false;
  set_bonded(false);
  if (link_ == LinkState::Linked || link_ == LinkState::Pairing) link_ = LinkState::Offline;
  avatar_ = Avatar::Idle;
  avatar_phone_.clear();
  if (on_forget_bond) on_forget_bond();
  show_toast(tr("Phone forgotten", "Телефон забыт"), now_ms_);
  (void)was_pairing;
  dirty_ = true;
}

// ---------------------------------------------------------------------------
// Time

void App::set_time(uint32_t epoch_sec, int16_t tz_min) {
  has_epoch_ = true;
  epoch_base_ = epoch_sec;
  epoch_base_ms_ = now_ms_;
  tz_min_ = tz_min;
  dirty_ = true;
}

uint32_t App::now_epoch() const {
  if (!has_epoch_) return 0;
  return epoch_base_ + (now_ms_ - epoch_base_ms_) / 1000u;
}

void App::tick(uint32_t now_ms) {
  now_ms_ = now_ms;
  gestures_.poll(now_ms);
  apply_avatar_auto();
  if (pairing_ && static_cast<int32_t>(now_ms - pairing_deadline_ms_) >= 0) {
    pairing_ = false;
    if (link_ == LinkState::Pairing) link_ = LinkState::Offline;
    show_toast(tr("Pairing timeout", "Время привязки истекло"), now_ms);
  }
  // A finished call leaves the Call screen after a short while.
  if (call_.phase == CallPhase::Ended && screen_ == Screen::Call && now_ms - call_.ended_ms > 6000) {
    call_.phase = CallPhase::None;
    set_screen(Screen::Idle);
  }
  // Clock minute change wakes the renderer.
  uint32_t clock_key = 0;
  if (has_epoch_) {
    uint32_t local = static_cast<uint32_t>(static_cast<int64_t>(now_epoch()) + tz_min_ * 60);
    clock_key = local / 60;
  } else {
    clock_key = now_ms / 60000;
  }
  if (clock_key != last_clock_min_) {
    last_clock_min_ = clock_key;
    dirty_ = true;
  }
  // Screen timeout: any button wakes it, otherwise it goes dark.
  if (screen_on() != (backlight_percent() != 0)) dirty_ = true;  // state change reflects in render
}

void App::apply_avatar_auto() {
  if (ptt_active_) {
    avatar_ = Avatar::Listening;
    return;
  }
  if (now_ms_ < offline_err_until_ms_) {
    avatar_ = Avatar::OfflineError;
    return;
  }
  if (now_ms_ < speaking_until_ms_) {
    avatar_ = Avatar::Speaking;
    return;
  }
  if (now_ms_ < thinking_until_ms_) {
    avatar_ = Avatar::Thinking;
    return;
  }
  if (call_.phase == CallPhase::Active) {
    avatar_ = Avatar::CallActive;
    return;
  }
  if (!avatar_phone_.empty()) {
    if (avatar_phone_ == "listening") avatar_ = Avatar::Listening;
    else if (avatar_phone_ == "thinking") avatar_ = Avatar::Thinking;
    else if (avatar_phone_ == "speaking") avatar_ = Avatar::Speaking;
    else if (avatar_phone_ == "ambient_rec") avatar_ = Avatar::AmbientRec;
    else if (avatar_phone_ == "call_active") avatar_ = Avatar::CallActive;
    else if (avatar_phone_ == "offline_error") avatar_ = Avatar::OfflineError;
    else avatar_ = Avatar::Idle;
    return;
  }
  avatar_ = Avatar::Idle;
}

void App::wake_display() {
  last_input_ms_ = now_ms_;
  dirty_ = true;
}

bool App::screen_on() const {
  if (settings_.screen_timeout_s == 0) return true;
  return (now_ms_ - last_input_ms_) < static_cast<uint32_t>(settings_.screen_timeout_s) * 1000u;
}

uint8_t App::backlight_percent() const { return screen_on() ? settings_.backlight_percent() : 0; }

// ---------------------------------------------------------------------------
// Link events

void App::on_link_up(bool bonded) {
  ping_pending_ = false;
  if (pairing_) {
    link_ = LinkState::Pairing;
    // PAIR_HELLO = [opcode][deviceId 6B][code 6 ASCII digits]
    const std::vector<uint8_t> hello = encode_pair_hello(device_id_, pair_code_.c_str());
    send_ctrl(hello);
    note_tx();
    dirty_ = true;
    return;
  }
  if (!bonded) {
    // Encrypted session without a bond or an open window: nothing to say.
    link_ = LinkState::Offline;
    dirty_ = true;
    return;
  }
  bonded_ = true;
  link_ = LinkState::Linked;
  // Bonded reconnect: PING/PONG confirms the session before UI_STATE flows.
  ping_seq_ = now_ms_;
  ping_pending_ = true;
  ping_sent_ms_ = now_ms_;
  send_ctrl(encode_ping());
  note_tx();
  dirty_ = true;
}

void App::on_link_down(std::string_view) {
  ping_pending_ = false;
  if (link_ == LinkState::Linked || link_ == LinkState::Pairing) link_ = LinkState::Offline;
  if (pairing_ && !bonded_) {
    // pairing window stays open: the next leg sends a fresh HELLO
  }
  if (ptt_active_) ptt_active_ = false;
  muted_ = false;
  if (call_.phase == CallPhase::Active) call_.state = kCallIdle;
  avatar_phone_.clear();
  gestures_.reset();
  dirty_ = true;
}

const std::string& App::begin_pairing(uint32_t now_ms) {
  uint8_t rnd[8] = {0};
  if (has_rng_) rng_(rnd, sizeof(rnd));
  else {
    for (size_t i = 0; i < sizeof(rnd); ++i) rnd[i] = static_cast<uint8_t>((now_ms >> (i * 4)) ^ (i * 37 + 11));
  }
  char code[7] = {0};
  make_pair_code(rnd, sizeof(rnd), now_ms, code);
  pair_code_.assign(code, 6);
  pairing_ = true;
  pairing_deadline_ms_ = now_ms + kPairWindowMs;
  if (link_ == LinkState::Linked) link_ = LinkState::Offline;
  else if (link_ == LinkState::Offline) link_ = LinkState::Pairing;
  gestures_.reset();
  dirty_ = true;
  return pair_code_;
}

void App::cancel_pairing() {
  if (!pairing_) return;
  pairing_ = false;
  if (link_ == LinkState::Pairing) link_ = LinkState::Offline;
  dirty_ = true;
}

int App::pair_seconds_left() const {
  if (!pairing_) return 0;
  if (static_cast<int32_t>(pairing_deadline_ms_ - now_ms_) <= 0) return 0;
  return static_cast<int>((pairing_deadline_ms_ - now_ms_ + 999) / 1000);
}

// ---------------------------------------------------------------------------
// Input

void App::on_key(uint8_t btn, bool down, uint32_t now_ms) {
  now_ms_ = now_ms;
  last_input_ms_ = now_ms;
  dirty_ = true;
  if (down) gestures_.press(btn, now_ms);
  else gestures_.release(btn, now_ms);
  gestures_.poll(now_ms);
}

void App::on_gesture(uint8_t btn, uint8_t gesture, uint32_t now_ms) {
  ButtonEvent ev;
  ev.btn = btn;
  ev.gesture = gesture;
  ev.seq = button_seq_;
  dispatch_gesture(ev, now_ms);
}

void App::set_screen(Screen s) {
  if (screen_ == s) return;
  screen_ = s;
  about_ = false;
  dirty_ = true;
}

void App::next_screen(int dir) {
  const Screen order[] = {Screen::Idle, Screen::Agent, Screen::Stickers, Screen::Call, Screen::Menu};
  int i = 0;
  for (int k = 0; k < 5; ++k)
    if (order[k] == screen_) i = k;
  i = (i + dir + 5) % 5;
  set_screen(order[i]);
}

void App::show_toast(std::string text, uint32_t now, uint32_t ms) {
  toast_ = std::move(text);
  toast_until_ms_ = now + ms;
  dirty_ = true;
}

void App::send_ctrl(const std::vector<uint8_t>& payload) { out_.push_back({Channel::Ctrl, payload}); }

void App::send_json(Channel ch, std::string text) {
  if (text.size() > kJsonCap) return;
  OutMsg m;
  m.channel = ch;
  m.data.assign(text.begin(), text.end());
  out_.push_back(std::move(m));
}

void App::send_json_value(Channel ch, const Value& v) { send_json(ch, v.dump()); }

std::vector<OutMsg> App::take_out() {
  std::vector<OutMsg> out;
  out.swap(out_);
  return out;
}

void App::ptt_start(uint32_t now) {
  if (muted_) {
    show_toast(tr("Mic muted", "Микрофон выключен"), now, 1200);
    return;
  }
  if (link_ != LinkState::Linked) {
    show_toast(tr("No phone link", "Нет связи с телефоном"), now, 1800);
    offline_err_until_ms_ = now + 1800;
    avatar_ = Avatar::OfflineError;
    dirty_ = true;
    return;
  }
  if (ptt_active_) return;
  ptt_active_ = true;
  send_ctrl(encode_ptt_state(kPttStart));
  note_tx();
  avatar_ = Avatar::Listening;
  dirty_ = true;
}

void App::ptt_stop(uint32_t now) {
  if (!ptt_active_) return;
  (void)now;
  ptt_active_ = false;
  send_ctrl(encode_ptt_state(kPttStop));
  note_tx();
  if (call_.phase == CallPhase::Active) call_.state = kCallActiveAgent;
  else thinking_until_ms_ = now_ms_ + 4000;
  avatar_ = call_.phase == CallPhase::Active ? Avatar::CallActive : Avatar::Thinking;
  dirty_ = true;
}

void App::dispatch_gesture(const ButtonEvent& ev, uint32_t now) {
  last_input_ms_ = now;
  dirty_ = true;
  // Local presses are mirrored to the phone as CTRL.BUTTON whenever linked.
  if (link_ == LinkState::Linked) {
    send_ctrl(encode_button(ev.btn, ev.gesture, ev.seq));
    note_tx();
  }
  const uint8_t b = ev.btn;
  const uint8_t g = ev.gesture;
  const bool hold_start = g == kHoldStart;
  const bool hold_release = g == kHoldRelease;
  const bool click = g == kClick;
  const bool dbl = g == kDouble;
  const bool lng = g == kLong;

  switch (screen_) {
    case Screen::Idle:
      if (b == kBtnTalk) {
        if (hold_start) ptt_start(now);
        else if (hold_release) ptt_stop(now);
        else if (click) set_screen(Screen::Agent);
        else if (dbl) next_screen(+1);
      } else if (b == kBtnUp) {
        if (click || dbl) next_screen(-1);
      } else if (b == kBtnDown) {
        if (click) next_screen(+1);
        else if (lng) {
          settings_.volume = static_cast<uint8_t>((settings_.volume + 1) % 6);
          if (storage_) settings_.save(*storage_);
          show_toast(std::string(tr("Sound", "Звук")) + " " + std::to_string(settings_.volume) + "/5", now);
        }
      }
      break;

    case Screen::Agent:
      if (b == kBtnTalk) {
        if (hold_start) ptt_start(now);
        else if (hold_release) ptt_stop(now);
        else if (dbl) set_screen(Screen::Idle);
      } else if (b == kBtnUp) {
        if ((click || dbl) && !chat_.empty() && chat_scroll_ + 1 < chat_.size()) ++chat_scroll_;
      } else if (b == kBtnDown) {
        if ((click || lng) && chat_scroll_ > 0) --chat_scroll_;
      }
      break;

    case Screen::Stickers:
      if (b == kBtnTalk) {
        if (click) {
          if (!stickers_.empty()) {
            const Sticker& s = stickers_[sticker_index_];
            send_json(Channel::Sticker, build_sticker_action(s.id, "accept"));
            note_tx();
            show_toast(tr("Sticker accepted", "Стикер принят"), now);
          }
        } else if (dbl) {
          if (!stickers_.empty()) {
            const Sticker& s = stickers_[sticker_index_];
            send_json(Channel::Sticker, build_sticker_action(s.id, "decline"));
            note_tx();
            show_toast(tr("Sticker declined", "Стикер отклонён"), now);
          }
        } else if (lng) {
          set_screen(Screen::Menu);
        }
      } else if (b == kBtnUp) {
        if ((click || dbl) && !stickers_.empty())
          sticker_index_ = (sticker_index_ + stickers_.size() - 1) % stickers_.size();
      } else if (b == kBtnDown) {
        if ((click || lng) && !stickers_.empty()) sticker_index_ = (sticker_index_ + 1) % stickers_.size();
      }
      break;

    case Screen::Call:
      if (call_.phase == CallPhase::Ringing) {
        if (b == kBtnTalk) {
          if (click) {
            send_ctrl(encode_call_action(kActAnswer));
            note_tx();
            call_.phase = CallPhase::Active;
            call_.started_ms = now;
            call_.state = kCallActiveAgent;
            show_toast(tr("Answered", "Ответ"), now);
          } else if (lng) {
            send_ctrl(encode_call_action(kActDecline));
            note_tx();
            call_.phase = CallPhase::Ended;
            call_.ended_ms = now;
            show_toast(tr("Declined", "Отклонён"), now);
          }
        }
      } else if (call_.phase == CallPhase::Active) {
        if (b == kBtnTalk) {
          if (hold_start) ptt_start(now);
          else if (hold_release) ptt_stop(now);
          else if (dbl) {
            send_ctrl(encode_call_action(kActEnd));
            note_tx();
            call_.duration_ms = now - call_.started_ms;
            call_.phase = CallPhase::Ended;
            call_.ended_ms = now;
          } else if (click) {
            send_ctrl(encode_call_action(kActIntercept));
            note_tx();
            show_toast(tr("Intercepted", "Перехват"), now);
          }
        } else if (b == kBtnUp) {
          if (click) {
            send_ctrl(encode_call_action(kActSpeaker));
            note_tx();
            call_.flags ^= kCallFlagSpeaker;
            show_toast(call_.flags ? tr("Speaker on", "Спикер вкл") : tr("Speaker off", "Спикер выкл"), now);
          }
        } else if (b == kBtnDown) {
          if (click) {
            muted_ = !muted_;
            show_toast(muted_ ? tr("Muted", "Микрофон выкл") : tr("Unmuted", "Микрофон вкл"), now);
          }
        }
      } else {
        // None or Ended: navigation stays local.
        if (b == kBtnTalk) {
          if (click) {
            if (call_.phase == CallPhase::Ended) {
              call_.phase = CallPhase::None;
              set_screen(Screen::Idle);
            } else {
              set_screen(Screen::Agent);
            }
          } else if (dbl) {
            set_screen(Screen::Idle);
          }
        } else if (b == kBtnUp) {
          if (click || dbl) next_screen(-1);
        } else if (b == kBtnDown) {
          if (click) next_screen(+1);
        }
      }
      break;

    case Screen::Menu:
      if (about_) {
        if (click || dbl || lng || hold_start) about_ = false;
        break;
      }
      if (b == kBtnTalk) {
        if (click) menu_select(now);
      } else if (b == kBtnUp) {
        if (click || dbl) menu_index_ = static_cast<uint8_t>((menu_index_ + kMenuItems - 1) % kMenuItems);
      } else if (b == kBtnDown) {
        if (lng) set_screen(Screen::Idle);
        else if (click || dbl) menu_index_ = static_cast<uint8_t>((menu_index_ + 1) % kMenuItems);
      }
      break;
  }
}

void App::menu_select(uint32_t now) {
  switch (menu_index_) {
    case 0:
      settings_.brightness = static_cast<uint8_t>(settings_.brightness >= 5 ? 1 : settings_.brightness + 1);
      if (storage_) settings_.save(*storage_);
      show_toast(std::string(tr("Brightness", "Яркость")) + " " + std::to_string(settings_.brightness) + "/5", now);
      break;
    case 1:
      settings_.volume = static_cast<uint8_t>((settings_.volume + 1) % 6);
      if (storage_) settings_.save(*storage_);
      show_toast(std::string(tr("Sound", "Звук")) + " " + std::to_string(settings_.volume) + "/5", now);
      break;
    case 2:
      settings_.lang = settings_.lang ? 0 : 1;
      if (storage_) settings_.save(*storage_);
      if (chat_demo_ || sticker_demo_) seed_demo();
      show_toast(settings_.lang ? "Язык: RU" : "Language: EN", now);
      break;
    case 3:
      about_ = true;
      break;
    case 4:
      if (bonded_) {
        forget_phone();
      } else {
        begin_pairing(now);
      }
      break;
    case 5:
      settings_.reset();
      if (storage_) settings_.save(*storage_);
      show_toast(tr("Settings reset", "Настройки сброшены"), now);
      break;
  }
  dirty_ = true;
}

// ---------------------------------------------------------------------------
// Inbound CTRL / JSON

void App::on_ctrl(const uint8_t* payload, size_t len) {
  if (!payload || len == 0) return;
  note_rx();
  const CtrlMsg m = parse_ctrl(payload, len);
  if (!m.valid) {
    dirty_ = true;
    return;
  }
  handle_ctrl_msg(m, now_ms_);
  dirty_ = true;
}

void App::handle_ctrl_msg(const CtrlMsg& m, uint32_t now) {
  switch (m.op) {
    case kPong:
      ping_pending_ = false;
      break;
    case kPing:
      send_ctrl(encode_pong(m.seq));
      note_tx();
      break;
    case kTimeSync:
      set_time(m.time.epoch, m.time.tz_min);
      break;
    case kCallState: {
      const uint8_t prev_state = call_.state;
      call_.state = m.call.state;
      call_.dir = m.call.dir;
      call_.flags = m.call.flags;
      call_.caller = m.call.caller;
      call_.summary = m.call.summary;
      switch (m.call.state) {
        case kCallIdle:
          call_.phase = CallPhase::None;
          muted_ = false;
          if (screen_ == Screen::Call) set_screen(Screen::Idle);
          break;
        case kCallRinging:
          if (prev_state != kCallRinging) {
            call_.transcript.clear();
            call_.duration_ms = 0;
            call_.started_ms = now;
            call_.ended_ms = 0;
            muted_ = false;
          }
          call_.phase = CallPhase::Ringing;
          set_screen(Screen::Call);
          break;
        case kCallActiveAgent:
        case kCallActiveUser:
          if (call_.phase != CallPhase::Active) call_.started_ms = now;
          call_.phase = CallPhase::Active;
          set_screen(Screen::Call);
          break;
        case kCallEnded:
          if (call_.phase == CallPhase::Active) call_.duration_ms = now - call_.started_ms;
          call_.phase = CallPhase::Ended;
          call_.ended_ms = now;
          muted_ = false;
          if (ptt_active_) {
            ptt_active_ = false;
            send_ctrl(encode_ptt_state(kPttCancel));
            note_tx();
          }
          set_screen(Screen::Call);
          break;
        default:
          break;
      }
      break;
    }
    case kPairAccept: {
      if (pairing_ && memcmp(m.device_id, device_id_, 6) == 0) {
        pairing_ = false;
        set_bonded(true);
        link_ = LinkState::Linked;
        ping_seq_ = now;
        ping_pending_ = true;
        ping_sent_ms_ = now;
        // Confirm the fresh session right away, as on a bonded reconnect.
        send_ctrl(encode_ping());
        note_tx();
        show_toast(tr("Paired", "Привязано"), now, 2000);
      }
      break;
    }
    case kPairReject:
      if (pairing_) {
        pairing_ = false;
        set_bonded(false);
        if (link_ == LinkState::Pairing || link_ == LinkState::Linked) link_ = LinkState::Offline;
        // The LE SC bond already exists in the SMP store at this point; wipe
        // it too, otherwise a retry would encrypt with the old LTK, no code.
        if (on_pair_reject) on_pair_reject();
        show_toast(tr("Pairing rejected", "Привязка отклонена"), now, 2000);
      }
      break;
    default:
      break;
  }
}

void App::on_json(Channel ch, std::string_view text) {
  note_rx();
  switch (ch) {
    case Channel::UiState:
      handle_ui_state(text);
      break;
    case Channel::Chat:
      handle_chat(text);
      break;
    case Channel::Sticker:
      handle_sticker(text);
      break;
    case Channel::Ota:
      handle_ota(text, now_ms_);
      break;
    default:
      break;
  }
  dirty_ = true;
}

void App::handle_ui_state(std::string_view text) {
  UiStateMsg m;
  std::string err;
  if (!parse_ui_state(text, m, &err)) return;
  if (link_ != LinkState::Linked) {
    // UI_STATE only flows on a live encrypted session.
    if (bonded_ && !pairing_) link_ = LinkState::Linked;
  }
  avatar_phone_ = m.avatar;
  if (m.has_battery) phone_battery_ = m.battery;
  title_ = m.title;
  subtitle_ = m.has_subtitle ? m.subtitle : "";
  badge_stickers_ = m.badge_stickers;
  badge_unread_ = m.badge_unread;
  if (m.has_clock) set_time(m.epoch, m.tz_min);
  const Screen before = screen_;
  // Only an explicitly present, known screen moves the UI; a UI_STATE
  // without "screen" (or with an unknown name) keeps the current screen.
  if (m.has_screen) {
    if (m.screen == "idle") set_screen(Screen::Idle);
    else if (m.screen == "agent") set_screen(Screen::Agent);
    else if (m.screen == "stickers") set_screen(Screen::Stickers);
    else if (m.screen == "call") set_screen(Screen::Call);
    else if (m.screen == "menu") set_screen(Screen::Menu);
  }
  // Short chirp only when the phone moves us onto Call or Stickers (§4.3).
  if (screen_ != before && (screen_ == Screen::Call || screen_ == Screen::Stickers) && on_alert) on_alert();
}

void App::clear_demo() {
  if (chat_demo_) {
    chat_.clear();
    chat_scroll_ = 0;
    chat_demo_ = false;
  }
  if (sticker_demo_) {
    stickers_.clear();
    sticker_index_ = 0;
    sticker_demo_ = false;
  }
}

void App::seed_demo() {
  chat_demo_ = true;
  chat_.clear();
  chat_.push_back({ChatEntry::Kind::User, tr("Book a table tonight", "Закажи столик на вечер"), "", "", false, 0});
  chat_.push_back({ChatEntry::Kind::Agent,
                   tr("Looking for free slots at 20:00", "Ищу свободные слоты на 20:00"), "LOCAL", "", false, 0});
  chat_scroll_ = 0;

  sticker_demo_ = true;
  stickers_.clear();
  Sticker s;
  s.id = "stk_demo";
  s.type = "CALL_DRAFT";
  s.title = tr("Call «Spicy»", "Позвонить в «Пряный»");
  s.subtitle = tr("Confirm the 20:00 booking", "Подтвердить бронь на 20:00");
  s.confidence = 0.87f;
  s.actions = {"accept", "decline"};
  stickers_.push_back(std::move(s));
  sticker_index_ = 0;
}

void App::handle_chat(std::string_view text) {
  ChatMsg m;
  std::string err;
  if (!parse_chat_stream(text, m, &err)) return;
  clear_demo();
  switch (m.kind) {
    case ChatKind::User:
      delta_acc_.clear();
      chat_.push_back({ChatEntry::Kind::User, m.text, "", "", false, 0});
      thinking_until_ms_ = now_ms_ + 8000;
      break;
    case ChatKind::Delta:
      delta_acc_ += m.text;
      if (!chat_.empty() && chat_.back().kind == ChatEntry::Kind::Agent && chat_.back().source.empty())
        chat_.back().text = delta_acc_;
      else
        chat_.push_back({ChatEntry::Kind::Agent, delta_acc_, "", "", false, 0});
      break;
    case ChatKind::Done:
      if (!delta_acc_.empty() && !chat_.empty() && chat_.back().kind == ChatEntry::Kind::Agent &&
          chat_.back().source.empty()) {
        chat_.back().text = m.text.empty() ? delta_acc_ : m.text;
        chat_.back().source = m.source;
      } else {
        chat_.push_back({ChatEntry::Kind::Agent, m.text, m.source, "", false, 0});
      }
      delta_acc_.clear();
      thinking_until_ms_ = 0;
      speaking_until_ms_ = now_ms_ + 2500;
      break;
    case ChatKind::Tool: {
      bool updated = false;
      if (m.status == "done") {
        for (auto it = chat_.rbegin(); it != chat_.rend(); ++it) {
          if (it->kind == ChatEntry::Kind::Tool && it->name == m.name && !it->tool_done) {
            it->tool_done = true;
            it->tool_ms = m.ms;
            updated = true;
            break;
          }
        }
      }
      if (!updated)
        chat_.push_back({ChatEntry::Kind::Tool, "", m.status, m.name, m.status == "done", m.ms});
      thinking_until_ms_ = now_ms_ + 8000;
      break;
    }
    case ChatKind::Error:
      chat_.push_back({ChatEntry::Kind::Error, m.message, "", "", false, 0});
      thinking_until_ms_ = 0;
      break;
  }
  if (chat_.size() > 32) chat_.erase(chat_.begin(), chat_.begin() + (chat_.size() - 32));
  if (chat_scroll_ >= chat_.size()) chat_scroll_ = chat_.empty() ? 0 : chat_.size() - 1;
  if (call_.phase == CallPhase::Active && !m.text.empty()) add_transcript((m.source.empty() ? "" : "A: ") + m.text);
}

void App::handle_sticker(std::string_view text) {
  StickerAlertMsg m;
  std::string err;
  if (!parse_sticker_alert(text, m, &err)) return;
  if (m.id.empty()) {
    // Empty id clears the current alert (docs/08 §4.3).
    clear_demo();
    stickers_.clear();
    sticker_index_ = 0;
    return;
  }
  clear_demo();
  Sticker s;
  s.id = m.id;
  s.type = m.type;
  s.title = m.title;
  s.subtitle = m.subtitle;
  s.confidence = m.confidence;
  s.actions = m.actions;
  bool found = false;
  for (size_t i = 0; i < stickers_.size(); ++i) {
    if (stickers_[i].id == s.id) {
      stickers_[i] = s;
      sticker_index_ = i;
      found = true;
      break;
    }
  }
  if (!found) {
    stickers_.push_back(s);
    sticker_index_ = stickers_.size() - 1;
  }
  if (call_.phase != CallPhase::Ringing) set_screen(Screen::Stickers);
}

void App::handle_ota(std::string_view text, uint32_t now) {
  (void)now;
  OtaMsg m;
  std::string err;
  if (!parse_ota_ctrl(text, m, &err)) return;
  if (m.cmd == "info") {
    const uint64_t free_b = has_ota_info_ ? ota_free_bytes_ : 0;
    send_json(Channel::Ota, build_ota_info_result(kFirmwareVersion, ota_slot_, free_b));
    note_tx();
  } else if (m.cmd == "reboot") {
    if (on_reboot) on_reboot();
  } else if (m.cmd == "begin" || m.cmd == "chunk" || m.cmd == "end") {
    send_json(Channel::Ota, build_ota_error("ota_not_supported"));
    note_tx();
  }
}

void App::on_audio_down(const uint8_t* packet, size_t len) {
  if (!packet || len == 0) return;
  speaking_until_ms_ = now_ms_ + 700;
  thinking_until_ms_ = 0;
  dirty_ = true;
}

void App::add_transcript(const std::string& line) {
  if (line.empty()) return;
  call_.transcript.push_back(line);
  if (call_.transcript.size() > 6) call_.transcript.erase(call_.transcript.begin());
}

// ---------------------------------------------------------------------------
// Rendering

void App::render(Canvas& c, uint32_t now_ms) {
  now_ms_ = now_ms;
  apply_avatar_auto();
  c.reset_clip();
  c.fill_rect(0, 0, kW, kH, kBg);
  switch (screen_) {
    case Screen::Idle: draw_idle(c, now_ms); break;
    case Screen::Agent: draw_agent(c, now_ms); break;
    case Screen::Stickers: draw_stickers(c, now_ms); break;
    case Screen::Call: draw_call(c, now_ms); break;
    case Screen::Menu: draw_menu(c, now_ms); break;
  }
  if (pairing_) draw_pair_overlay(c, now_ms);
  draw_toast(c);
  dirty_ = false;
}

void App::draw_status_bar(Canvas& c, uint32_t) {
  c.fill_rect(0, 0, kW, kStatusH, kSurface);
  c.fill_rect(0, kStatusH - 1, kW, 1, kElevated);
  const uint16_t link_col = link_ == LinkState::Linked ? kMint : link_ == LinkState::Pairing ? kAmber : kDanger;
  c.fill_circle(12, 11, 4, link_col);
  const char* label = link_ == LinkState::Linked ? "LINKED" : link_ == LinkState::Pairing ? "PAIRING" : "OFFLINE";
  c.text(22, 7, label, 1, link_col);

  const int pct = (link_ == LinkState::Linked && phone_battery_ >= 0) ? phone_battery_ : status_.battery_pct;
  const std::string pct_s = pct >= 0 ? std::to_string(pct) + "%" : "--%";
  const int tw = Canvas::text_width(pct_s, 1);
  c.text(166 - tw, 7, pct_s, 1, kText);
  draw_battery_icon(c, 196, 6, pct);
  if (badge_stickers_ > 0 || badge_unread_ > 0) {
    // Small unread dot next to the pill.
    c.fill_circle(178, 11, 3, kMagenta);
  }
}

void App::draw_battery_icon(Canvas& c, int x, int y, int pct) {
  c.rect(x, y, 22, 11, kDim);
  c.fill_rect(x + 22, y + 3, 2, 5, kDim);
  if (pct >= 0) {
    const int w = std::clamp(pct, 0, 100) * 18 / 100;
    const uint16_t col = pct <= 15 ? kDanger : pct <= 35 ? kAmber : kMint;
    if (w > 0) c.fill_rect(x + 2, y + 2, w, 7, col);
  }
}

void App::draw_hints(Canvas& c, const char* line) {
  c.fill_rect(0, kHintY, kW, kH - kHintY, kSurface);
  c.fill_rect(0, kHintY, kW, 1, kElevated);
  draw_centered(c, kHintY + 7, line, 1, kDim);
}

void App::draw_offline_badge(Canvas& c) {
  if (link_ == LinkState::Linked) return;
  const char* t = link_ == LinkState::Pairing ? "PAIRING" : "OFFLINE";
  const uint16_t col = link_ == LinkState::Pairing ? kAmber : kDanger;
  c.fill_round_rect(88, 27, 64, 16, 4, col);
  draw_centered(c, 32, t, 1, kBg);
}

void App::draw_toast(Canvas& c) {
  if (!toast_active() || toast_.empty()) return;
  const int w = Canvas::text_width(toast_, 1) + 16;
  const int x = (kW - w) / 2;
  c.fill_round_rect(x, 176, w, 18, 5, kElevated);
  c.rect(x, 176, w, 18, kAmber);
  c.text(x + 8, 181, toast_, 1, kText);
}

void App::draw_idle(Canvas& c, uint32_t now) {
  draw_status_bar(c, now);
  if (link_ != LinkState::Linked) draw_offline_badge(c);

  const int clock_y = link_ != LinkState::Linked ? 50 : 36;
  const bool ru = settings_.lang != 0;
  std::string clock, date;
  if (has_epoch_) {
    clock = fmt_clock(now_epoch(), tz_min_);
    date = fmt_date(now_epoch(), tz_min_, ru);
  } else {
    const uint32_t secs = now / 1000u;
    char buf[8];
    snprintf(buf, sizeof(buf), "%02u:%02u", static_cast<unsigned>((secs / 60) % 60), static_cast<unsigned>(secs % 60));
    clock = buf;
    date = tr("uptime", "аптайм");
  }
  draw_centered(c, clock_y, clock, 4, kText);
  draw_centered(c, clock_y + 32, date, 1, kDim);

  // Mascot region: 240x... center (120, top .. top+avail).
  const int top = link_ != LinkState::Linked ? 96 : 86;
  const int avail = 80;
  const bool talking = avatar_ == Avatar::Speaking || ptt_active_;
  const bool listening = avatar_ == Avatar::Listening || ptt_active_;
  if (mascot_) {
    mascot_(c, 120, top, avail, now, talking, listening);
  } else {
    const uint16_t col = avatar_ == Avatar::OfflineError ? kDanger
                         : avatar_ == Avatar::Thinking  ? kViolet
                         : avatar_ == Avatar::Speaking || ptt_active_ ? kMagenta
                         : avatar_ == Avatar::CallActive ? kAmber
                                                     : kMint;
    const int r = 28;
    const int cx = 120, cy = top + avail / 2;
    c.ring(cx, cy, r, 3, col);
    c.fill_circle(cx - 9, cy - 6, 4, kText);
    c.fill_circle(cx + 9, cy - 6, 4, kText);
    if (talking) c.fill_round_rect(cx - 9, cy + 8, 18, 8, 3, kText);
    else c.fill_rect(cx - 9, cy + 11, 18, 2, kText);
    if (listening) c.ring(cx, cy, r + 6, 1, col);
  }

  const char* av = "IDLE";
  switch (avatar_) {
    case Avatar::Idle: av = "IDLE"; break;
    case Avatar::Listening: av = "LISTENING"; break;
    case Avatar::Thinking: av = "THINKING"; break;
    case Avatar::Speaking: av = "SPEAKING"; break;
    case Avatar::AmbientRec: av = "AMBIENT REC"; break;
    case Avatar::CallActive: av = "CALL ACTIVE"; break;
    case Avatar::OfflineError: av = "NO LINK"; break;
  }
  const uint16_t av_col = avatar_ == Avatar::OfflineError ? kDanger : avatar_ == Avatar::Listening ? kCyan : kMint;
  draw_centered(c, 180, av, 1, av_col);
  if (!title_.empty()) draw_centered(c, 192, clip_cols(title_, 36), 1, kText);
  else if (!subtitle_.empty()) draw_centered(c, 192, clip_cols(subtitle_, 36), 1, kDim);

  draw_hints(c, tr("HOLD=TALK 1x=AGENT 2x=NEXT UP/DN", "HOLD=TALK 1x=АГЕНТ 2x=ДАЛЕЕ UP/DN"));
}

void App::draw_agent(Canvas& c, uint32_t now) {
  draw_status_bar(c, now);
  if (link_ != LinkState::Linked) draw_offline_badge(c);
  c.text(10, 44, "POTSY", 2, kCyan);

  const char* st = nullptr;
  uint16_t st_col = kDim;
  if (ptt_active_) {
    st = "LISTENING";
    st_col = kMagenta;
  } else if (now < speaking_until_ms_) {
    st = "SPEAKING";
    st_col = kMint;
  } else if (now < thinking_until_ms_) {
    st = "THINKING";
    st_col = kViolet;
  } else {
    for (auto it = chat_.rbegin(); it != chat_.rend(); ++it) {
      if (it->kind == ChatEntry::Kind::Agent && !it->source.empty()) {
        st = it->source == "CLOUD" ? "CLOUD" : "LOCAL";
        st_col = it->source == "CLOUD" ? kAmber : kMint;
        break;
      }
    }
  }
  if (st) {
    const int w = Canvas::text_width(st, 1);
    c.fill_round_rect(230 - w - 10, 48, w + 10, 14, 4, kElevated);
    c.text(230 - w - 5, 52, st, 1, st_col);
  }

  const int top = link_ != LinkState::Linked ? 64 : 58;
  const int bottom = 168;
  int y_bottom = bottom;
  const size_t n = chat_.size();
  size_t back = std::min(chat_scroll_, n > 0 ? n - 1 : 0);
  for (size_t k = 0; k < n; ++k) {
    const size_t idx = n - 1 - back - k;
    if (back + k >= n) break;
    const ChatEntry& e = chat_[idx];
    uint16_t accent = kViolet;
    if (e.kind == ChatEntry::Kind::User) accent = kCyan;
    else if (e.kind == ChatEntry::Kind::Error) accent = kDanger;
    else if (e.kind == ChatEntry::Kind::Tool) accent = kAmber;
    else if (e.source == "LOCAL") accent = kMint;

    std::vector<std::string> lines;
    if (e.kind == ChatEntry::Kind::Tool) {
      lines.push_back(clip_cols(std::string("> ") + e.name + (e.tool_done ? " done" : " ...") +
                                    (e.tool_done && e.tool_ms > 0 ? " " + std::to_string(e.tool_ms) + "ms" : ""),
                                32));
    } else {
      lines = hg::wrap_text(e.text, 32);
      if (lines.empty()) lines.push_back("");
    }
    const int h = 8 + static_cast<int>(lines.size()) * 9;
    if (y_bottom - h < top) break;
    y_bottom -= h;
    c.fill_round_rect(12, y_bottom, 216, h, 4, kElevated);
    if (e.kind == ChatEntry::Kind::User) c.fill_rect(224, y_bottom + 2, 3, h - 4, accent);
    else c.fill_rect(13, y_bottom + 2, 3, h - 4, accent);
    int y = y_bottom + 4;
    for (const auto& line : lines) {
      c.text(20, y, line, 1, e.kind == ChatEntry::Kind::Error ? kDanger : kText);
      y += 9;
    }
    y_bottom -= 2;
  }
  if (chat_.empty()) {
    draw_centered(c, 100, tr("No messages yet", "Сообщений пока нет"), 1, kDim);
  }

  if (ptt_active_) {
    // Recording spectrum: 15 bars animated from the clock.
    const int bars = 15;
    const uint32_t tick = now / 70u;
    for (int i = 0; i < bars; ++i) {
      const uint32_t hsh = (tick * 2654435761u) ^ (static_cast<uint32_t>(i) * 40503u);
      const int h = 3 + static_cast<int>((hsh >> 8) % 16u);
      const int x = 120 - bars * 6 / 2 + i * 6;
      c.fill_rect(x, 194 - h, 4, h, kMagenta);
    }
  }
  draw_hints(c, tr("HOLD=TALK 2x=IDLE UP/DN=SCROLL", "HOLD=TALK 2x=IDLE UP/DN=ЛИСТ"));
}

void App::draw_stickers(Canvas& c, uint32_t now) {
  draw_status_bar(c, now);
  if (link_ != LinkState::Linked) draw_offline_badge(c);
  if (stickers_.empty()) {
    draw_centered(c, 104, tr("No stickers", "Нет стикеров"), 2, kDim);
    draw_hints(c, tr("HOLD=MENU TALK=OK 2x=NO", "HOLD=МЕНЮ TALK=OK 2x=НЕТ"));
    return;
  }
  if (sticker_index_ >= stickers_.size()) sticker_index_ = stickers_.size() - 1;
  const Sticker& s = stickers_[sticker_index_];
  const uint16_t accent = accent_for_sticker(s.type);

  c.rect(4, 42, 232, 168, accent);
  c.rect(5, 43, 230, 166, accent);
  c.text(12, 48, clip_cols("STICKER / " + (s.type.empty() ? std::string("NOTE") : s.type), 26), 1, accent);
  const std::string idx = std::to_string(sticker_index_ + 1) + "/" + std::to_string(stickers_.size());
  c.text(230 - Canvas::text_width(idx, 1), 48, idx, 1, kDim);

  int y = 68;
  const auto title_lines = hg::wrap_text(s.title, 18);
  for (size_t i = 0; i < title_lines.size() && i < 2; ++i) {
    c.text(12, y, title_lines[i], 2, kText);
    y += 20;
  }
  if (!s.subtitle.empty()) {
    const auto sub_lines = hg::wrap_text(s.subtitle, 34);
    for (size_t i = 0; i < sub_lines.size() && i < 2; ++i) {
      c.text(12, y, sub_lines[i], 1, kDim);
      y += 11;
    }
  }
  // Confidence bar.
  const int conf = static_cast<int>(std::clamp(s.confidence, 0.0f, 1.0f) * 100.0f + 0.5f);
  c.text(12, 172, "CONFIDENCE " + std::to_string(conf) + "%", 1, kDim);
  c.fill_round_rect(12, 184, 216, 8, 3, kElevated);
  if (conf > 0) c.fill_round_rect(12, 184, std::max(6, 216 * conf / 100), 8, 3, accent);
  if (!s.actions.empty()) {
    std::string act;
    for (size_t i = 0; i < s.actions.size() && i < 3; ++i) {
      if (i) act += " / ";
      act += s.actions[i];
    }
    c.text(12, 198, clip_cols(act, 34), 1, kMint);
  }
  draw_hints(c, tr("TALK=OK 2x=NO UP/DN HOLD=MENU", "TALK=OK 2x=НЕТ UP/DN HOLD=МЕНЮ"));
}

void App::draw_call(Canvas& c, uint32_t now) {
  draw_status_bar(c, now);
  if (link_ != LinkState::Linked) draw_offline_badge(c);

  if (call_.phase == CallPhase::None) {
    draw_centered(c, 96, tr("No active call", "Нет активного звонка"), 2, kDim);
    draw_hints(c, tr("UP/DN=SCREENS TALK=AGENT", "UP/DN=ЭКРАНЫ TALK=АГЕНТ"));
    return;
  }

  const char* caller = call_.caller.empty() ? tr("Unknown", "Неизвестный") : call_.caller.c_str();
  draw_centered(c, 32, clip_cols(caller, 18), 2, kText);

  const char* st = call_.phase == CallPhase::Ringing ? "RINGING"
                  : call_.phase == CallPhase::Active ? "ACTIVE"
                                                  : "ENDED";
  const uint16_t col = call_.phase == CallPhase::Ringing ? kAmber
                      : call_.phase == CallPhase::Active ? kMint
                                                     : kDanger;
  const std::string pill = std::string(call_.dir ? "OUT " : "IN ") + st;
  const int pw = Canvas::text_width(pill, 1) + 16;
  c.fill_round_rect((kW - pw) / 2, 62, pw, 16, 4, col);
  draw_centered(c, 67, pill, 1, kBg);

  if (!call_.summary.empty()) {
    const auto lines = hg::wrap_text(call_.summary, 34);
    int y = 84;
    for (size_t i = 0; i < lines.size() && i < 3; ++i) {
      c.text(12, y, lines[i], 1, kDim);
      y += 11;
    }
  }

  uint32_t secs = 0;
  if (call_.phase == CallPhase::Active) secs = (now - call_.started_ms) / 1000u;
  else if (call_.phase == CallPhase::Ended) secs = call_.duration_ms / 1000u;
  char dur[12];
  if (call_.phase == CallPhase::Ringing) snprintf(dur, sizeof(dur), "--:--");
  else snprintf(dur, sizeof(dur), "%02u:%02u", static_cast<unsigned>(secs / 60), static_cast<unsigned>(secs % 60));
  draw_centered(c, 124, dur, 2, kText);

  if (call_.flags & kCallFlagSpeaker) {
    c.text(10, 124, "SPK", 1, kMint);
  }
  if (muted_) {
    const int w = Canvas::text_width("MUTE", 1);
    c.text(230 - w, 124, "MUTE", 1, kDanger);
  }

  // Live transcript: last 3 lines.
  int ty = 152;
  const size_t total = call_.transcript.size();
  const size_t first = total > 3 ? total - 3 : 0;
  for (size_t i = first; i < total; ++i) {
    c.text(12, ty, clip_cols(call_.transcript[i], 36), 1, i + 1 == total ? kText : kDim);
    ty += 12;
  }

  if (call_.phase == CallPhase::Ringing)
    draw_hints(c, tr("TALK=ANSWER HOLD=DECLINE", "TALK=ОТВЕТ HOLD=ОТКЛОН"));
  else if (call_.phase == CallPhase::Active)
    draw_hints(c, tr("HOLD=TALK 2x=END UP=SPK DN=MUTE", "HOLD=TALK 2x=СТОП UP=СПК DN=MUTE"));
  else
    draw_hints(c, tr("TALK=OK", "TALK=OK"));
}

void App::draw_menu(Canvas& c, uint32_t now) {
  draw_status_bar(c, now);
  if (link_ != LinkState::Linked) draw_offline_badge(c);
  const bool ru = settings_.lang != 0;

  if (about_) {
    draw_centered(c, 34, ru ? "О ПРОШИВКЕ" : "ABOUT", 2, kCyan);
    char buf[56];
    int y = 62;
    auto line = [&](const std::string& s, uint16_t col = kText) {
      c.text(10, y, clip_cols(s, 38), 1, col);
      y += 15;
    };
    line(std::string("Potsy Link ") + kFirmwareVersion, kText);
    line(std::string("Board: ") + (status_.board.empty() ? std::string("-") : status_.board), kDim);
    snprintf(buf, sizeof(buf), "%s: %d%% %s", ru ? "Батарея" : "Battery", status_.battery_pct,
             status_.charging ? "CHG" : "");
    line(buf, kDim);
    line("RAM free: " + std::to_string(status_.free_heap / 1024) + " KB", kDim);
    line("BLE MAC: " + (status_.mac.empty() ? std::string("--:--:--:--:--:--") : status_.mac), kDim);
    line(std::string("MTU ") + std::to_string(status_.mtu) + "  RX " + std::to_string(rx_count_) + "  TX " +
             std::to_string(tx_count_),
         kDim);
    line(std::string("Link: ") + (link_ == LinkState::Linked ? "LINKED" : link_ == LinkState::Pairing ? "PAIRING" : "OFFLINE"),
         link_ == LinkState::Linked ? kMint : kAmber);
    draw_hints(c, tr("TALK=BACK", "TALK=НАЗАД"));
    return;
  }

  draw_centered(c, 30, ru ? "МЕНЮ" : "MENU", 2, kCyan);
  const char* labels[6];
  std::string values[6];
  labels[0] = ru ? "Яркость" : "Brightness";
  values[0] = std::to_string(settings_.brightness) + "/5";
  labels[1] = ru ? "Звук" : "Sound";
  values[1] = std::to_string(settings_.volume) + "/5";
  labels[2] = ru ? "Язык" : "Language";
  values[2] = settings_.lang ? "RU" : "EN";
  labels[3] = ru ? "О прошивке" : "About firmware";
  labels[4] = bonded_ ? (ru ? "Забыть телефон" : "Forget phone") : (ru ? "Привязать телефон" : "Pair phone");
  labels[5] = ru ? "Сброс настроек" : "Reset settings";

  int y = 60;
  for (uint8_t i = 0; i < kMenuItems; ++i) {
    const bool sel = i == menu_index_;
    if (sel) {
      c.fill_round_rect(8, y - 3, 224, 22, 5, kElevated);
      c.fill_rect(8, y - 1, 3, 18, kCyan);
    }
    c.text(18, y + 1, clip_cols(labels[i], 24), 1, sel ? kText : kDim);
    if (!values[i].empty()) {
      const int w = Canvas::text_width(values[i], 1);
      c.text(228 - w, y + 1, values[i], 1, sel ? kMint : kDim);
    }
    y += 25;
  }
  draw_hints(c, tr("TALK=OK UP/DN HOLD=DN BACK", "TALK=OK UP/DN HOLD=DN НАЗАД"));
}

void App::draw_pair_overlay(Canvas& c, uint32_t now) {
  (void)now;
  c.fill_round_rect(24, 66, 192, 116, 8, kSurface);
  c.rect(24, 66, 192, 116, kViolet);
  draw_centered(c, 76, tr("PAIRING", "ПРИВЯЗКА"), 2, kViolet);
  std::string pretty;
  for (size_t i = 0; i < pair_code_.size(); ++i) {
    if (i == 3) pretty += ' ';
    pretty += pair_code_[i];
  }
  draw_centered(c, 98, pretty.empty() ? "------" : pretty, 3, kText);
  draw_centered(c, 132, tr("Enter code on phone", "Введите код на телефоне"), 1, kDim);
  const std::string left = std::to_string(pair_seconds_left()) + "s";
  draw_centered(c, 158, left, 1, kAmber);
}

}  // namespace hg::potsy
