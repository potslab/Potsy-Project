// Potsy Link host tests: framing, CTRL opcodes, JSON schemas, pairing helpers,
// the button gesture detector, the button table (docs/08 §3) and the screens.
#include <cstdio>
#include <cstring>
#include <map>
#include <string>
#include <vector>

#include "check.hpp"
#include "hg/canvas.hpp"
#include "hg/potsy_app.hpp"
#include "hg/potsy_link.hpp"

using namespace hg::potsy;

namespace {

struct FakeStorage final : hg::Storage {
  std::map<std::string, std::string> kv;
  std::optional<std::string> get(std::string_view key) override {
    auto it = kv.find(std::string(key));
    if (it == kv.end()) return std::nullopt;
    return it->second;
  }
  bool set(std::string_view key, std::string_view value) override {
    kv[std::string(key)] = std::string(value);
    return true;
  }
  void erase(std::string_view key) override { kv.erase(std::string(key)); }
};

std::string hex(const std::vector<uint8_t>& b) {
  std::string s;
  char buf[4];
  for (uint8_t x : b) {
    snprintf(buf, sizeof(buf), "%02x", x);
    s += buf;
  }
  return s;
}

bool has_ctrl(const std::vector<OutMsg>& out, uint8_t op) {
  for (const auto& m : out)
    if (m.channel == Channel::Ctrl && !m.data.empty() && m.data[0] == op) return true;
  return false;
}

const OutMsg* find_json(const std::vector<OutMsg>& out, Channel ch) {
  for (const auto& m : out)
    if (m.channel == ch) return &m;
  return nullptr;
}

std::string json_text(const OutMsg& m) { return std::string(m.data.begin(), m.data.end()); }

void feed(App& a, Channel ch, const std::string& text) {
  a.on_json(ch, text);
  a.tick(a.now_ms());
}

void feed_ctrl(App& a, const std::vector<uint8_t>& payload) {
  a.on_ctrl(payload.data(), payload.size());
  a.tick(a.now_ms());
}

// Button helpers: drive the App through the same timing the port uses.
void tap(App& a, uint8_t btn, uint32_t t) {
  a.on_key(btn, true, t);
  a.on_key(btn, false, t + 40);
  a.tick(t + 40 + 360);
}

void dbl(App& a, uint8_t btn, uint32_t t) {
  a.on_key(btn, true, t);
  a.on_key(btn, false, t + 40);
  a.on_key(btn, true, t + 140);
  a.on_key(btn, false, t + 180);
  a.tick(t + 200);
}

void long_press(App& a, uint8_t btn, uint32_t t) {
  a.on_key(btn, true, t);
  a.tick(t + 1210);
  a.on_key(btn, false, t + 1230);
  a.tick(t + 1240);
}

void hold(App& a, uint8_t btn, uint32_t t, uint32_t dur = 300) {
  a.on_key(btn, true, t);
  a.tick(t + 160);
  a.on_key(btn, false, t + dur);
  a.tick(t + dur + 10);
}

App linked_app(FakeStorage& st) {
  App a;
  a.attach_storage(&st);
  const uint8_t id[6] = {1, 2, 3, 4, 5, 6};
  a.set_device_id(id);
  a.tick(1000);
  a.on_link_up(true);
  a.take_out();  // drop the PING
  return a;
}

const uint8_t kMac[6] = {0x24, 0x6f, 0x28, 0xaa, 0xbb, 0xcc};
const uint8_t kDev[6] = {0, 1, 2, 3, 4, 5};

}  // namespace

// ---------------------------------------------------------------------------
// Framing

TEST("potsy framing: [len u16le][payload], MTU chunking and reassembly") {
  std::vector<uint8_t> payload(600);
  for (size_t i = 0; i < payload.size(); ++i) payload[i] = static_cast<uint8_t>(i * 7 + 3);
  std::vector<std::vector<uint8_t>> chunks;
  CHECK(Framer::send(payload.data(), payload.size(), 247,
                     [&chunks](const uint8_t* c, size_t n) {
                       chunks.emplace_back(c, c + n);
                       return true;
                     }));
  CHECK_EQ(chunks.size(), static_cast<size_t>(3));  // 602 bytes / 244 per chunk
  CHECK_EQ(chunks[0].size(), static_cast<size_t>(244));
  CHECK_EQ(chunks[0][0], static_cast<uint8_t>(600 & 0xff));
  CHECK_EQ(chunks[0][1], static_cast<uint8_t>(600 >> 8));
  CHECK(chunks[2].size() <= 244);

  Framer rx(kJsonCap);
  std::vector<uint8_t> frame;
  bool got = false;
  for (const auto& c : chunks) {
    CHECK(!got);
    got = rx.feed(c.data(), c.size(), frame);
  }
  CHECK(got);
  CHECK(frame == payload);
  CHECK_EQ(rx.dropped(), static_cast<size_t>(0));
}

TEST("potsy framing: two frames in one chunk and oversize resync") {
  std::vector<uint8_t> chunk;
  chunk.push_back(2);
  chunk.push_back(0);
  chunk.push_back(0x7f);
  chunk.push_back(1);
  chunk.push_back(3);
  chunk.push_back(0);
  chunk.push_back(0x10);
  chunk.push_back(0);
  chunk.push_back(0);
  Framer rx(kCtrlCap);
  std::vector<uint8_t> frame;
  CHECK(rx.feed(chunk.data(), chunk.size(), frame));
  CHECK_EQ(frame.size(), static_cast<size_t>(2));
  CHECK_EQ(frame[0], static_cast<uint8_t>(0x7f));
  CHECK(rx.feed(nullptr, 0, frame));
  CHECK_EQ(frame.size(), static_cast<size_t>(3));
  CHECK_EQ(frame[0], static_cast<uint8_t>(0x10));

  // A length above the cap drops everything buffered (resync).
  Framer cap(kCtrlCap);
  const uint8_t big[3] = {0x01, 0x03, 0x00};  // 769 > 512
  CHECK(!cap.feed(big, sizeof(big), frame));
  CHECK_EQ(cap.dropped(), static_cast<size_t>(1));
  const uint8_t ok[4] = {1, 0, 0x01, 0};
  CHECK(cap.feed(ok, sizeof(ok), frame));
  CHECK_EQ(frame.size(), static_cast<size_t>(1));
  CHECK_EQ(frame[0], static_cast<uint8_t>(kPing));

  // Exactly the cap passes, cap+1 is dropped.
  std::vector<uint8_t> at_cap(kCtrlCap, 0x55);
  CHECK(Framer::send(at_cap.data(), at_cap.size(), 247, [](const uint8_t*, size_t) { return true; }));
  Framer fcap(kCtrlCap);
  CHECK(Framer::send(at_cap.data(), at_cap.size(), 247,
                     [&fcap, &frame](const uint8_t* c, size_t n) {
                       if (fcap.feed(c, n, frame)) return false;
                       return true;
                     }) == false);
  CHECK_EQ(frame.size(), kCtrlCap);
  CHECK_EQ(kCtrlCap, static_cast<size_t>(512));
  CHECK_EQ(kJsonCap, static_cast<size_t>(2048));
}

// ---------------------------------------------------------------------------
// CTRL opcodes

TEST("potsy ctrl: every opcode encodes and parses per §4.2") {
  CHECK(hex(encode_ping()) == "01");
  const CtrlMsg ping = parse_ctrl(encode_ping().data(), 1);
  CHECK(ping.valid);
  CHECK_EQ(ping.op, static_cast<uint8_t>(kPing));

  const auto pong = encode_pong(0x11223344);
  CHECK(hex(pong) == "0244332211");
  const CtrlMsg pm = parse_ctrl(pong.data(), pong.size());
  CHECK(pm.valid);
  CHECK_EQ(pm.seq, static_cast<uint32_t>(0x11223344));

  const auto btn = encode_button(kBtnUp, kDouble, 0x1234);
  CHECK(hex(btn) == "1001013412");
  const CtrlMsg bm = parse_ctrl(btn.data(), btn.size());
  CHECK(bm.valid);
  CHECK_EQ(bm.op, static_cast<uint8_t>(kButton));

  const std::vector<uint8_t> ts = {kTimeSync, 0x00, 0x3a, 0xce, 0x69, 0xb4, 0x00};  // tz +180
  const CtrlMsg tm = parse_ctrl(ts.data(), ts.size());
  CHECK(tm.valid);
  CHECK_EQ(tm.time.epoch, static_cast<uint32_t>(0x69ce3a00));
  CHECK_EQ(tm.time.tz_min, static_cast<int16_t>(180));

  CallStateMsg cs;
  cs.state = kCallRinging;
  cs.dir = 0;
  cs.flags = kCallFlagSpeaker;
  cs.caller = "Пряный";
  cs.summary = "Бронь на 20:00";
  const auto cse = encode_call_state(cs);
  const CtrlMsg cm = parse_ctrl(cse.data(), cse.size());
  CHECK(cm.valid);
  CHECK(cm.call == cs);

  const auto ca = encode_call_action(kActSpeaker);
  CHECK(hex(ca) == "2104");
  const CtrlMsg cam = parse_ctrl(ca.data(), ca.size());
  CHECK(cam.valid);
  CHECK_EQ(cam.action, static_cast<uint8_t>(kActSpeaker));

  const char code[6] = {'1', '2', '3', '4', '5', '6'};
  const auto ph = encode_pair_hello(kDev, code);
  CHECK_EQ(ph.size(), static_cast<size_t>(13));
  const CtrlMsg phm = parse_ctrl(ph.data(), ph.size());
  CHECK(phm.valid);
  CHECK(memcmp(phm.device_id, kDev, 6) == 0);
  CHECK_EQ(phm.code, std::string("123456"));

  const std::vector<uint8_t> pa = {kPairAccept, 9, 8, 7, 6, 5, 4};
  const CtrlMsg pam = parse_ctrl(pa.data(), pa.size());
  CHECK(pam.valid);
  CHECK_EQ(pam.device_id[0], static_cast<uint8_t>(9));
  const std::vector<uint8_t> rej_bytes = {kPairReject};
  CHECK(parse_ctrl(rej_bytes.data(), rej_bytes.size()).valid);

  const auto ptt = encode_ptt_state(kPttStart);
  CHECK(hex(ptt) == "4000");
  CHECK_EQ(parse_ctrl(ptt.data(), ptt.size()).ptt, static_cast<uint8_t>(0));
  CHECK_EQ(encode_ptt_state(kPttStop)[1], static_cast<uint8_t>(1));
  CHECK_EQ(encode_ptt_state(kPttCancel)[1], static_cast<uint8_t>(2));

  const auto ack = encode_ack(kTimeSync, kAckOk);
  CHECK(hex(ack) == "7f1100");
  const CtrlMsg ackm = parse_ctrl(ack.data(), ack.size());
  CHECK(ackm.valid);
  CHECK_EQ(ackm.ref_op, static_cast<uint8_t>(kTimeSync));
  CHECK_EQ(ackm.ack_status, static_cast<uint8_t>(0));
}

TEST("potsy ctrl: malformed payloads are rejected") {
  CHECK(!parse_ctrl(nullptr, 0).valid);
  const std::vector<uint8_t> unknown = {0x55};
  CHECK(!parse_ctrl(unknown.data(), unknown.size()).valid);
  const std::vector<uint8_t> short_pong = {kPong, 1, 2};
  CHECK(!parse_ctrl(short_pong.data(), short_pong.size()).valid);
  const std::vector<uint8_t> trailing = {kPing, 0};
  CHECK(!parse_ctrl(trailing.data(), trailing.size()).valid);
  const std::vector<uint8_t> bad_code = {kPairHello, 1, 2, 3, 4, 5, 6, '1', '2', 'a', '4', '5', '6'};
  CHECK(!parse_ctrl(bad_code.data(), bad_code.size()).valid);
  const std::vector<uint8_t> trunc_call = {kCallState, 1, 0, 0, 5, 0, 'a'};
  CHECK(!parse_ctrl(trunc_call.data(), trunc_call.size()).valid);
  const std::vector<uint8_t> bad_action = {kCallAction};
  CHECK(!parse_ctrl(bad_action.data(), bad_action.size()).valid);
  const std::vector<uint8_t> bad_ack = {kAck, 1};
  CHECK(!parse_ctrl(bad_ack.data(), bad_ack.size()).valid);
}

// ---------------------------------------------------------------------------
// JSON schemas

TEST("potsy json: UI_STATE per §4.3") {
  const char* text =
      "{\"screen\":\"agent\",\"avatar\":\"thinking\",\"link\":\"linked\",\"battery\":74,\"fw\":\"0.1.0\","
      "\"clock\":{\"epoch\":1766314800,\"tzMin\":180},\"title\":\"Сегодня\",\"subtitle\":null,"
      "\"badge\":{\"stickers\":2,\"unread\":1}}";
  UiStateMsg m;
  std::string err;
  CHECK(parse_ui_state(text, m, &err));
  CHECK(m.valid);
  CHECK_EQ(m.screen, std::string("agent"));
  CHECK_EQ(m.avatar, std::string("thinking"));
  CHECK_EQ(m.link, std::string("linked"));
  CHECK(m.has_battery);
  CHECK_EQ(m.battery, 74);
  CHECK_EQ(m.fw, std::string("0.1.0"));
  CHECK(m.has_clock);
  CHECK_EQ(m.epoch, static_cast<uint32_t>(1766314800));
  CHECK_EQ(m.tz_min, static_cast<int16_t>(180));
  CHECK_EQ(m.title, std::string("Сегодня"));
  CHECK(m.has_subtitle);
  CHECK(m.subtitle.empty());
  CHECK_EQ(m.badge_stickers, 2);
  CHECK_EQ(m.badge_unread, 1);
  CHECK(m.has_screen);

  // A UI_STATE without "screen" does not invent one (absent = keep screen).
  UiStateMsg no_screen;
  CHECK(parse_ui_state("{\"avatar\":\"speaking\",\"battery\":80}", no_screen, &err));
  CHECK(no_screen.valid);
  CHECK(!no_screen.has_screen);
  CHECK(no_screen.screen.empty());
  CHECK(no_screen.has_battery);
  CHECK_EQ(no_screen.battery, 80);

  UiStateMsg bad;
  CHECK(!parse_ui_state("{not json", bad, &err));
  CHECK(!parse_ui_state("[1,2]", bad, &err));
}

TEST("potsy json: CHAT_STREAM all variants") {
  ChatMsg m;
  std::string err;
  CHECK(parse_chat_stream("{\"t\":\"user\",\"text\":\"Закажи столик на вечер\"}", m, &err));
  CHECK(m.kind == ChatKind::User);
  CHECK_EQ(m.text, std::string("Закажи столик на вечер"));
  CHECK(parse_chat_stream("{\"t\":\"delta\",\"text\":\"Ищу свободные\"}", m, &err));
  CHECK(m.kind == ChatKind::Delta);
  CHECK_EQ(m.text, std::string("Ищу свободные"));
  CHECK(parse_chat_stream(
      "{\"t\":\"done\",\"text\":\"Столик на 20:00 в «Пряном» подтверждён.\",\"source\":\"LOCAL\"}", m, &err));
  CHECK(m.kind == ChatKind::Done);
  CHECK_EQ(m.source, std::string("LOCAL"));
  CHECK(parse_chat_stream("{\"t\":\"tool\",\"name\":\"phone_prepare_call\",\"status\":\"start\"}", m, &err));
  CHECK(m.kind == ChatKind::Tool);
  CHECK_EQ(m.name, std::string("phone_prepare_call"));
  CHECK_EQ(m.status, std::string("start"));
  CHECK(parse_chat_stream("{\"t\":\"tool\",\"name\":\"phone_prepare_call\",\"status\":\"done\",\"ms\":420}", m, &err));
  CHECK_EQ(m.status, std::string("done"));
  CHECK_EQ(m.ms, 420);
  CHECK(parse_chat_stream("{\"t\":\"error\",\"message\":\"Нет связи с облаком\"}", m, &err));
  CHECK(m.kind == ChatKind::Error);
  CHECK_EQ(m.message, std::string("Нет связи с облаком"));
  CHECK(!parse_chat_stream("{\"t\":\"bogus\"}", m, &err));
  CHECK(!parse_chat_stream("нет json", m, &err));
}

TEST("potsy json: STICKER_ALERT, OTA_CTRL and outbound builders") {
  StickerAlertMsg s;
  std::string err;
  CHECK(parse_sticker_alert(
      "{\"id\":\"stk_1042\",\"type\":\"CALL_DRAFT\",\"title\":\"Позвонить в «Пряный»\","
      "\"subtitle\":\"Подтвердить бронь на 20:00\",\"confidence\":0.87,\"actions\":[\"accept\",\"decline\"]}",
      s, &err));
  CHECK_EQ(s.id, std::string("stk_1042"));
  CHECK_EQ(s.type, std::string("CALL_DRAFT"));
  CHECK_EQ(s.title, std::string("Позвонить в «Пряный»"));
  CHECK_EQ(s.subtitle, std::string("Подтвердить бронь на 20:00"));
  CHECK(s.confidence > 0.86f && s.confidence < 0.88f);
  CHECK_EQ(s.actions.size(), static_cast<size_t>(2));
  CHECK_EQ(s.actions[0], std::string("accept"));
  CHECK_EQ(s.actions[1], std::string("decline"));

  OtaMsg o;
  CHECK(parse_ota_ctrl("{\"cmd\":\"info\"}", o, &err));
  CHECK_EQ(o.cmd, std::string("info"));
  CHECK(parse_ota_ctrl("{\"cmd\":\"info_result\",\"fw\":\"0.1.0\",\"slot\":\"ota_0\",\"free\":1340000}", o, &err));
  CHECK_EQ(o.cmd, std::string("info_result"));
  CHECK(o.has_free);
  CHECK_EQ(o.free_bytes, static_cast<uint64_t>(1340000));
  CHECK(parse_ota_ctrl("{\"cmd\":\"reboot\"}", o, &err));
  CHECK(!parse_ota_ctrl("{}", o, &err));

  CHECK_EQ(build_sticker_action("stk_1042", "accept"),
           std::string("{\"id\":\"stk_1042\",\"action\":\"accept\"}"));
  CHECK_EQ(build_sticker_action("stk_1042", "decline"),
           std::string("{\"id\":\"stk_1042\",\"action\":\"decline\"}"));
  CHECK_EQ(build_chat_user("hi"), std::string("{\"t\":\"user\",\"text\":\"hi\"}"));
  const std::string info = build_ota_info_result("0.1.0", "ota_0", 1340000);
  OtaMsg back;
  CHECK(parse_ota_ctrl(info, back, &err));
  CHECK_EQ(back.cmd, std::string("info_result"));
  CHECK_EQ(back.fw, std::string("0.1.0"));
  CHECK_EQ(back.slot, std::string("ota_0"));
  CHECK_EQ(back.free_bytes, static_cast<uint64_t>(1340000));
  CHECK_EQ(build_ota_error("ota_not_supported"), std::string("{\"cmd\":\"error\",\"reason\":\"ota_not_supported\"}"));
}

TEST("potsy identity: device id from MAC and 6-digit pairing code") {
  uint8_t id[6] = {0};
  device_id_from_mac(kMac, id);
  uint8_t id2[6] = {0};
  device_id_from_mac(kMac, id2);
  CHECK(memcmp(id, id2, 6) == 0);
  uint8_t other_mac[6] = {0x24, 0x6f, 0x28, 0xaa, 0xbb, 0xcd};
  uint8_t id3[6] = {0};
  device_id_from_mac(other_mac, id3);
  CHECK(memcmp(id, id3, 6) != 0);

  char code[7] = {0};
  const uint8_t rnd[8] = {1, 2, 3, 4, 5, 6, 7, 8};
  make_pair_code(rnd, sizeof(rnd), 42, code);
  CHECK_EQ(strlen(code), static_cast<size_t>(6));
  for (int i = 0; i < 6; ++i) CHECK(code[i] >= '0' && code[i] <= '9');
  char code2[7] = {0};
  make_pair_code(rnd, sizeof(rnd), 43, code2);
  CHECK(strcmp(code, code2) != 0);
}

// ---------------------------------------------------------------------------
// Gesture detector

TEST("potsy gestures: click after the double window, double, long, hold") {
  std::vector<ButtonEvent> evs;
  GestureDetector g([&evs](const ButtonEvent& e) { evs.push_back(e); });
  g.press(kBtnTalk, 0);
  g.release(kBtnTalk, 100);
  g.poll(350);  // 250 ms after release: still inside the 350 ms double window
  CHECK(evs.empty());
  g.poll(451);  // 351 ms after release
  CHECK_EQ(evs.size(), static_cast<size_t>(1));
  CHECK(evs[0].gesture == kClick);
  CHECK_EQ(evs[0].btn, static_cast<uint8_t>(kBtnTalk));

  evs.clear();
  g.press(kBtnUp, 1000);
  g.release(kBtnUp, 1040);
  g.press(kBtnUp, 1140);  // within 350 ms of the first release
  g.release(kBtnUp, 1180);
  CHECK_EQ(evs.size(), static_cast<size_t>(1));
  CHECK(evs[0].gesture == kDouble);
  CHECK_EQ(evs[0].btn, static_cast<uint8_t>(kBtnUp));

  evs.clear();
  g.press(kBtnDown, 2000);
  g.poll(2000 + GestureDetector::kLongMs - 10);
  CHECK(evs.empty());
  g.poll(2000 + GestureDetector::kLongMs);
  CHECK_EQ(evs.size(), static_cast<size_t>(1));
  CHECK(evs[0].gesture == kLong);
  g.release(kBtnDown, 2000 + GestureDetector::kLongMs + 10);
  CHECK_EQ(evs.size(), static_cast<size_t>(1));  // LONG does not also emit a click

  // TALK held past LONG emits both: HOLD_START (PTT) at 150 ms and LONG at
  // 1200 ms (screens where a long TALK means something else: Stickers, Call).
  evs.clear();
  g.press(kBtnTalk, 4000);
  g.poll(4000 + 150);
  CHECK_EQ(evs.size(), static_cast<size_t>(1));
  CHECK(evs[0].gesture == kHoldStart);
  g.poll(4000 + 1200);
  CHECK_EQ(evs.size(), static_cast<size_t>(2));
  CHECK(evs[1].gesture == kLong);
  g.release(kBtnTalk, 4300);  // release while held past LONG: HOLD_RELEASE only
  CHECK_EQ(evs.size(), static_cast<size_t>(3));
  CHECK(evs[2].gesture == kHoldRelease);

  // UP does not emit HOLD_START (PTT is TALK only).
  evs.clear();
  g.press(kBtnUp, 5000);
  g.poll(5000 + 200);
  CHECK(evs.empty());
  g.release(kBtnUp, 5200);
  g.poll(5200 + 400);
  CHECK_EQ(evs.size(), static_cast<size_t>(1));
  CHECK(evs[0].gesture == kClick);
}

// ---------------------------------------------------------------------------
// Button table and screens

TEST("potsy offline demo: navigation works, PTT shows no-link toast") {
  FakeStorage st;
  App a;
  a.attach_storage(&st);
  a.tick(1000);
  CHECK(a.screen() == Screen::Idle);
  CHECK(a.link() == LinkState::Offline);
  // Demo data gives the offline demo something to show.
  CHECK(!a.chat().empty());
  CHECK(!a.stickers().empty());

  tap(a, kBtnTalk, 1100);  // click -> Agent
  CHECK(a.screen() == Screen::Agent);
  dbl(a, kBtnTalk, 2000);  // Agent double TALK -> Idle
  CHECK(a.screen() == Screen::Idle);
  tap(a, kBtnUp, 3000);  // Idle UP -> previous screen (Menu)
  CHECK(a.screen() == Screen::Menu);
  long_press(a, kBtnDown, 4000);  // Menu DOWN long -> back/exit (Idle)
  CHECK(a.screen() == Screen::Idle);
  dbl(a, kBtnTalk, 5000);  // Idle double TALK -> next screen (Agent)
  CHECK(a.screen() == Screen::Agent);
  tap(a, kBtnDown, 6000);  // Agent DOWN scrolls messages, does not change screen
  CHECK(a.screen() == Screen::Agent);
  // Agent UP scrolls messages up (does not change screen either).
  tap(a, kBtnUp, 6500);
  CHECK(a.screen() == Screen::Agent);

  // Offline PTT: hold TALK - no PTT_STATE, no mic, toast shown.
  a.take_out();
  hold(a, kBtnTalk, 7000, 300);
  CHECK(!a.ptt_active());
  CHECK(!a.mic_wanted());
  CHECK(has_ctrl(a.take_out(), kPttState) == false);
  a.settings().lang = 1;  // RU toast text
  a.tick(8000);
  hold(a, kBtnTalk, 8100, 300);
  CHECK(a.toast_active());
  CHECK(a.toast() == "Нет связи с телефоном");
  CHECK(!a.ptt_active());
}

TEST("potsy linked: CTRL.BUTTON mirrored, PTT START/STOP, time sync") {
  FakeStorage st;
  App a = linked_app(st);
  CHECK(a.link() == LinkState::Linked);
  a.tick(1200);

  // Linked button press emits both the action and CTRL.BUTTON.
  a.take_out();
  tap(a, kBtnUp, 1300);  // Idle UP -> previous screen (Menu)
  auto out = a.take_out();
  CHECK(a.screen() == Screen::Menu);
  bool saw_button = false;
  for (const auto& m : out) {
    if (m.channel == Channel::Ctrl && m.data.size() == 5 && m.data[0] == kButton) {
      CHECK_EQ(m.data[1], static_cast<uint8_t>(kBtnUp));
      CHECK_EQ(m.data[2], static_cast<uint8_t>(kClick));
      saw_button = true;
    }
  }
  CHECK(saw_button);

  // Back to Idle: UP click from Menu moves the selection, DOWN long exits.
  long_press(a, kBtnDown, 2500);
  CHECK(a.screen() == Screen::Idle);
  a.take_out();

  // PTT: TALK hold -> PTT_STATE START, release -> STOP.
  a.on_key(kBtnTalk, true, 3000);
  a.tick(3160);
  CHECK(a.ptt_active());
  CHECK(a.mic_wanted());
  auto p1 = a.take_out();
  bool start = false;
  for (const auto& m : p1)
    if (m.channel == Channel::Ctrl && m.data.size() == 2 && m.data[0] == kPttState && m.data[1] == kPttStart)
      start = true;
  CHECK(start);
  a.on_key(kBtnTalk, false, 3400);
  a.tick(3410);
  CHECK(!a.ptt_active());
  auto p2 = a.take_out();
  bool stop = false;
  for (const auto& m : p2)
    if (m.channel == Channel::Ctrl && m.data.size() == 2 && m.data[0] == kPttState && m.data[1] == kPttStop)
      stop = true;
  CHECK(stop);

  // TIME_SYNC sets the clock and TIME_SYNC parses tz offset.
  const std::vector<uint8_t> ts = {kTimeSync, 0x00, 0x3a, 0xce, 0x69, 0xb4, 0x00};
  feed_ctrl(a, ts);
  CHECK(a.has_time());
  CHECK_EQ(a.now_epoch(), static_cast<uint32_t>(0x69ce3a00));
  a.tick(a.now_ms() + 2000);  // the clock advances with uptime
  CHECK_EQ(a.now_epoch(), static_cast<uint32_t>(0x69ce3a00 + 2));
}

TEST("potsy pairing: code, PAIR_HELLO, accept/reject, bond in storage") {
  FakeStorage st;
  App a;
  a.attach_storage(&st);
  a.set_device_id(kDev);
  a.tick(1000);
  const std::string code = a.begin_pairing(1000);
  CHECK_EQ(code.size(), static_cast<size_t>(6));
  CHECK(a.pairing_active());
  CHECK(a.link() == LinkState::Pairing);
  for (char c : code) CHECK(c >= '0' && c <= '9');
  CHECK_EQ(a.pair_code(), code);

  a.on_link_up(false);
  auto out = a.take_out();
  bool hello = false;
  for (const auto& m : out) {
    if (m.channel == Channel::Ctrl && m.data.size() == 13 && m.data[0] == kPairHello) {
      CHECK(memcmp(m.data.data() + 1, kDev, 6) == 0);
      CHECK_EQ(std::string(m.data.begin() + 7, m.data.end()), code);
      hello = true;
    }
  }
  CHECK(hello);
  CHECK(a.link() == LinkState::Pairing);

  // Wrong device id is ignored.
  const std::vector<uint8_t> wrong = {kPairAccept, 9, 9, 9, 9, 9, 9};
  feed_ctrl(a, wrong);
  CHECK(a.pairing_active());
  CHECK(!a.bonded());

  std::vector<uint8_t> accept = {kPairAccept, kDev[0], kDev[1], kDev[2], kDev[3], kDev[4], kDev[5]};
  feed_ctrl(a, accept);
  CHECK(!a.pairing_active());
  CHECK(a.bonded());
  CHECK(a.link() == LinkState::Linked);
  CHECK_EQ(st.kv["potsy_bonded"], std::string("1"));

  // Reject path on a fresh window.
  App b;
  FakeStorage st2;
  b.attach_storage(&st2);
  b.set_device_id(kDev);
  b.tick(100);
  b.begin_pairing(100);
  b.on_link_up(false);
  b.take_out();
  const std::vector<uint8_t> rej = {kPairReject};
  feed_ctrl(b, rej);
  CHECK(!b.pairing_active());
  CHECK(!b.bonded());
  CHECK(b.link() == LinkState::Offline);

  // Window expiry closes pairing.
  App c;
  FakeStorage st3;
  c.attach_storage(&st3);
  c.tick(100);
  c.begin_pairing(100);
  c.tick(100 + kPairWindowMs + 1);
  CHECK(!c.pairing_active());
}

TEST("potsy pairing: PAIR_REJECT clears bond and fires on_pair_reject") {
  FakeStorage st;
  st.kv["potsy_bonded"] = "1";  // a bond flag from an earlier pairing
  App a;
  a.attach_storage(&st);
  a.set_device_id(kDev);
  a.tick(1000);
  CHECK(a.bonded());
  a.begin_pairing(1000);
  a.on_link_up(false);
  a.take_out();  // drop PAIR_HELLO
  int rejected = 0;
  a.on_pair_reject = [&rejected] { ++rejected; };
  const std::vector<uint8_t> rej = {kPairReject};
  feed_ctrl(a, rej);
  CHECK_EQ(rejected, 1);
  CHECK(!a.pairing_active());
  CHECK(!a.bonded());
  CHECK(a.link() == LinkState::Offline);
  CHECK_EQ(st.kv["potsy_bonded"], std::string("0"));
}

TEST("potsy chat stream: bubbles, source, tool and error") {
  FakeStorage st;
  App a = linked_app(st);
  feed(a, Channel::Chat, "{\"t\":\"user\",\"text\":\"Закажи столик на вечер\"}");
  feed(a, Channel::Chat, "{\"t\":\"tool\",\"name\":\"phone_prepare_call\",\"status\":\"start\"}");
  feed(a, Channel::Chat, "{\"t\":\"delta\",\"text\":\"Ищу \"}");
  feed(a, Channel::Chat, "{\"t\":\"delta\",\"text\":\"свободные\"}");
  feed(a, Channel::Chat,
       "{\"t\":\"done\",\"text\":\"Столик на 20:00 в «Пряном» подтверждён.\",\"source\":\"LOCAL\"}");
  feed(a, Channel::Chat, "{\"t\":\"tool\",\"name\":\"phone_prepare_call\",\"status\":\"done\",\"ms\":420}");
  feed(a, Channel::Chat, "{\"t\":\"error\",\"message\":\"Нет связи с облаком\"}");

  CHECK_EQ(a.chat().size(), static_cast<size_t>(4));
  CHECK(a.chat()[0].kind == ChatEntry::Kind::User);
  CHECK(a.chat()[1].kind == ChatEntry::Kind::Tool);
  CHECK_EQ(a.chat()[1].name, std::string("phone_prepare_call"));
  CHECK(a.chat()[1].tool_done);
  CHECK_EQ(a.chat()[1].tool_ms, 420);
  CHECK(a.chat()[2].kind == ChatEntry::Kind::Agent);
  CHECK_EQ(a.chat()[2].text, std::string("Столик на 20:00 в «Пряном» подтверждён."));
  CHECK_EQ(a.chat()[2].source, std::string("LOCAL"));
  CHECK(a.chat()[3].kind == ChatEntry::Kind::Error);
  CHECK_EQ(a.chat()[3].text, std::string("Нет связи с облаком"));
}

TEST("potsy chat/sticker/call/ota inbound handling") {
  FakeStorage st;
  App a = linked_app(st);
  feed(a, Channel::Chat, "{\"t\":\"user\",\"text\":\"Закажи столик на вечер\"}");
  feed(a, Channel::Chat, "{\"t\":\"tool\",\"name\":\"phone_prepare_call\",\"status\":\"start\"}");
  feed(a, Channel::Chat, "{\"t\":\"delta\",\"text\":\"Ищу \"}");
  feed(a, Channel::Chat, "{\"t\":\"delta\",\"text\":\"свободные\"}");
  feed(a, Channel::Chat,
       "{\"t\":\"done\",\"text\":\"Столик на 20:00 в «Пряном» подтверждён.\",\"source\":\"LOCAL\"}");
  feed(a, Channel::Chat, "{\"t\":\"error\",\"message\":\"Нет связи с облаком\"}");

  const auto& chat = a.chat();
  CHECK_EQ(chat.size(), static_cast<size_t>(4));  // user, tool, agent(done), error
  CHECK(chat[0].kind == ChatEntry::Kind::User);
  CHECK_EQ(chat[0].text, std::string("Закажи столик на вечер"));
  CHECK(chat[2].kind == ChatEntry::Kind::Agent);
  CHECK_EQ(chat[2].text, std::string("Столик на 20:00 в «Пряном» подтверждён."));
  CHECK_EQ(chat[2].source, std::string("LOCAL"));
  CHECK(chat[3].kind == ChatEntry::Kind::Error);
  CHECK_EQ(chat[3].text, std::string("Нет связи с облаком"));

  // STICKER_ALERT switches to Stickers; TALK click/double send accept/decline.
  feed(a, Channel::Sticker,
       "{\"id\":\"stk_1042\",\"type\":\"CALL_DRAFT\",\"title\":\"Позвонить в «Пряный»\","
       "\"subtitle\":\"Подтвердить бронь на 20:00\",\"confidence\":0.87,\"actions\":[\"accept\",\"decline\"]}");
  CHECK(a.screen() == Screen::Stickers);
  CHECK_EQ(a.stickers().size(), static_cast<size_t>(1));
  a.take_out();
  tap(a, kBtnTalk, 5000);
  auto out = a.take_out();
  const OutMsg* sm = find_json(out, Channel::Sticker);
  CHECK(sm != nullptr);
  if (sm) CHECK_EQ(json_text(*sm), std::string("{\"id\":\"stk_1042\",\"action\":\"accept\"}"));

  dbl(a, kBtnTalk, 6000);
  out = a.take_out();
  sm = find_json(out, Channel::Sticker);
  CHECK(sm != nullptr);
  if (sm) CHECK_EQ(json_text(*sm), std::string("{\"id\":\"stk_1042\",\"action\":\"decline\"}"));

  // Long TALK on Stickers -> Menu.
  long_press(a, kBtnTalk, 7000);
  CHECK(a.screen() == Screen::Menu);

  // CALL_STATE RINGING -> Call screen, ANSWER on click.
  CallStateMsg cs;
  cs.state = kCallRinging;
  cs.caller = "Пряный";
  cs.summary = "Бронь на 20:00";
  feed_ctrl(a, encode_call_state(cs));
  CHECK(a.screen() == Screen::Call);
  CHECK(a.call().phase == CallPhase::Ringing);
  a.take_out();
  tap(a, kBtnTalk, 8000);
  out = a.take_out();
  bool answer = false, speaker = false, end_call = false;
  for (const auto& m : out)
    if (m.channel == Channel::Ctrl && m.data.size() == 2 && m.data[0] == kCallAction && m.data[1] == kActAnswer)
      answer = true;
  CHECK(answer);
  CHECK(a.call().phase == CallPhase::Active);

  // ACTIVE: UP click -> SPEAKER; TALK double -> END.
  a.take_out();
  tap(a, kBtnUp, 9000);
  out = a.take_out();
  for (const auto& m : out)
    if (m.channel == Channel::Ctrl && m.data.size() == 2 && m.data[0] == kCallAction && m.data[1] == kActSpeaker)
      speaker = true;
  CHECK(speaker);
  dbl(a, kBtnTalk, 10000);
  out = a.take_out();
  for (const auto& m : out)
    if (m.channel == Channel::Ctrl && m.data.size() == 2 && m.data[0] == kCallAction && m.data[1] == kActEnd) end_call = true;
  CHECK(end_call);
  CHECK(a.call().phase == CallPhase::Ended);

  // CALL_STATE ENDED overrides the local phase and keeps the screen on Call.
  cs.state = kCallEnded;
  feed_ctrl(a, encode_call_state(cs));
  CHECK(a.call().phase == CallPhase::Ended);

  // OTA: info -> info_result; begin -> ota_not_supported; reboot -> callback.
  a.set_ota_info(1340000, "ota_0");
  a.take_out();
  feed(a, Channel::Ota, "{\"cmd\":\"info\"}");
  out = a.take_out();
  const OutMsg* om = find_json(out, Channel::Ota);
  CHECK(om != nullptr);
  if (om) {
    OtaMsg resp;
    std::string err;
    CHECK(parse_ota_ctrl(json_text(*om), resp, &err));
    CHECK_EQ(resp.cmd, std::string("info_result"));
    CHECK_EQ(resp.fw, std::string("0.1.0"));
    CHECK_EQ(resp.slot, std::string("ota_0"));
    CHECK_EQ(resp.free_bytes, static_cast<uint64_t>(1340000));
  }
  feed(a, Channel::Ota, "{\"cmd\":\"begin\"}");
  out = a.take_out();
  om = find_json(out, Channel::Ota);
  CHECK(om != nullptr);
  if (om) CHECK_EQ(json_text(*om), std::string("{\"cmd\":\"error\",\"reason\":\"ota_not_supported\"}"));
  bool rebooted = false;
  a.on_reboot = [&rebooted] { rebooted = true; };
  feed(a, Channel::Ota, "{\"cmd\":\"reboot\"}");
  CHECK(rebooted);
}

TEST("potsy UI_STATE: phone drives screen, avatar, clock, battery") {
  FakeStorage st;
  App a = linked_app(st);
  feed(a, Channel::UiState,
       "{\"screen\":\"stickers\",\"avatar\":\"speaking\",\"link\":\"linked\",\"battery\":74,\"fw\":\"0.1.0\","
       "\"clock\":{\"epoch\":1766314800,\"tzMin\":180},\"title\":\"Сегодня\",\"subtitle\":null,"
       "\"badge\":{\"stickers\":2,\"unread\":1}}");
  CHECK(a.screen() == Screen::Stickers);
  CHECK(a.has_time());
  feed(a, Channel::UiState, "{\"screen\":\"agent\",\"avatar\":\"thinking\",\"link\":\"linked\"}");
  CHECK(a.screen() == Screen::Agent);
  CHECK(a.avatar() == Avatar::Thinking);
}

TEST("potsy UI_STATE: missing or unknown screen keeps the current screen") {
  FakeStorage st;
  App a = linked_app(st);
  feed(a, Channel::UiState, "{\"screen\":\"stickers\",\"avatar\":\"idle\",\"link\":\"linked\"}");
  CHECK(a.screen() == Screen::Stickers);
  // No screen field: the screen stays, the other fields still apply.
  feed(a, Channel::UiState, "{\"avatar\":\"speaking\",\"battery\":80}");
  CHECK(a.screen() == Screen::Stickers);
  CHECK(a.avatar() == Avatar::Speaking);
  // Unknown screen name is ignored as well.
  feed(a, Channel::UiState, "{\"screen\":\"bogus\",\"avatar\":\"idle\"}");
  CHECK(a.screen() == Screen::Stickers);
}

TEST("potsy present stickers and empty id clears") {
  FakeStorage st;
  App a = linked_app(st);
  feed(a, Channel::Sticker, "{\"id\":\"stk_1\",\"type\":\"TASK\",\"title\":\"One\",\"confidence\":0.5}");
  feed(a, Channel::Sticker, "{\"id\":\"stk_2\",\"type\":\"NOTE\",\"title\":\"Two\",\"confidence\":0.9}");
  CHECK_EQ(a.stickers().size(), static_cast<size_t>(2));
  CHECK_EQ(a.sticker_index(), static_cast<size_t>(1));
  tap(a, kBtnUp, 3000);  // previous sticker
  CHECK_EQ(a.sticker_index(), static_cast<size_t>(0));
  tap(a, kBtnDown, 4000);  // next sticker
  CHECK_EQ(a.sticker_index(), static_cast<size_t>(1));
  feed(a, Channel::Sticker, "{\"id\":\"\"}");
  CHECK(a.stickers().empty());
}

TEST("potsy menu: brightness, sound, language, about, reset, forget phone") {
  FakeStorage st;
  App a = linked_app(st);
  a.tick(2000);
  // Reach Menu from Idle with UNDER? Idle UP goes to previous (Menu).
  tap(a, kBtnUp, 2100);
  CHECK(a.screen() == Screen::Menu);
  CHECK_EQ(a.menu_index(), static_cast<uint8_t>(0));

  // Item 0: brightness cycles 3 -> 4 and persists.
  tap(a, kBtnTalk, 3000);
  CHECK_EQ(a.settings().brightness, static_cast<uint8_t>(4));
  CHECK_EQ(st.kv["potsy_br"], std::string("4"));
  CHECK_EQ(a.backlight_percent(), static_cast<uint8_t>(85));
  for (int i = 0; i < 4; ++i) tap(a, kBtnTalk, 3100 + i * 500);  // 4->5->1->2->3
  CHECK_EQ(a.settings().brightness, static_cast<uint8_t>(3));

  // Item 1: sound cycles and maps to speaker percent.
  tap(a, kBtnDown, 6000);
  CHECK_EQ(a.menu_index(), static_cast<uint8_t>(1));
  tap(a, kBtnTalk, 6500);
  CHECK_EQ(a.settings().volume, static_cast<uint8_t>(4));
  CHECK_EQ(a.settings().speaker_percent(), static_cast<uint8_t>(80));
  CHECK_EQ(st.kv["potsy_vol"], std::string("4"));

  // Item 2: language EN -> RU.
  tap(a, kBtnDown, 7000);
  tap(a, kBtnTalk, 7500);
  CHECK_EQ(a.settings().lang, static_cast<uint8_t>(1));

  // Item 3: about screen opens and any gesture closes it.
  tap(a, kBtnDown, 8000);
  tap(a, kBtnTalk, 8500);
  CHECK(a.in_about());
  tap(a, kBtnTalk, 9000);
  CHECK(!a.in_about());

  // Item 4: bonded -> forget phone clears bond and fires the callback.
  tap(a, kBtnDown, 10000);
  bool forgot = false;
  a.on_forget_bond = [&forgot] { forgot = true; };
  tap(a, kBtnTalk, 10500);
  CHECK(forgot);
  CHECK(!a.bonded());
  CHECK_EQ(st.kv["potsy_bonded"], std::string("0"));

  // Item 5: reset settings restores defaults.
  tap(a, kBtnDown, 11000);
  tap(a, kBtnTalk, 11500);
  CHECK_EQ(a.settings().brightness, static_cast<uint8_t>(3));
  CHECK_EQ(a.settings().volume, static_cast<uint8_t>(3));
  CHECK_EQ(a.settings().lang, static_cast<uint8_t>(0));

  // Pairing from the menu after forget: item 4 now opens the pairing window.
  tap(a, kBtnDown, 12000);  // 5 -> 0
  for (int i = 0; i < 4; ++i) tap(a, kBtnDown, 12500 + i * 500);
  CHECK_EQ(a.menu_index(), static_cast<uint8_t>(4));
  tap(a, kBtnTalk, 15000);
  CHECK(a.pairing_active());
  CHECK_EQ(a.pair_code().size(), static_cast<size_t>(6));
}

TEST("potsy settings: persisted load and screen timeout") {
  FakeStorage st;
  st.kv["potsy_br"] = "5";
  st.kv["potsy_vol"] = "1";
  st.kv["potsy_lang"] = "1";
  st.kv["potsy_toff"] = "10";
  st.kv["potsy_bonded"] = "1";
  App a;
  a.attach_storage(&st);
  CHECK_EQ(a.settings().brightness, static_cast<uint8_t>(5));
  CHECK_EQ(a.settings().backlight_percent(), static_cast<uint8_t>(100));
  CHECK_EQ(a.settings().volume, static_cast<uint8_t>(1));
  CHECK_EQ(a.settings().lang, static_cast<uint8_t>(1));
  CHECK_EQ(a.settings().screen_timeout_s, static_cast<uint8_t>(10));
  CHECK(a.bonded());

  a.tick(1000);
  CHECK(a.screen_on());
  CHECK_EQ(a.backlight_percent(), static_cast<uint8_t>(100));
  a.tick(1000 + 11000);  // past the 10 s timeout
  CHECK(!a.screen_on());
  CHECK_EQ(a.backlight_percent(), static_cast<uint8_t>(0));
  a.on_key(kBtnTalk, true, 13000);  // any button wakes it
  CHECK(a.screen_on());
  a.on_key(kBtnTalk, false, 13050);
}

TEST("potsy render smoke: every screen draws content on 240x240") {
  FakeStorage st;
  App a;
  a.attach_storage(&st);
  a.tick(1000);
  std::vector<uint16_t> fb(240 * 240, 0);
  hg::Canvas c(fb.data(), 240, 240, false);

  auto counts_ink = [&]() {
    int n = 0;
    for (uint16_t p : fb)
      if (p != 0) ++n;
    return n;
  };

  // Idle offline demo.
  a.render(c, 1000);
  CHECK(counts_ink() > 2000);

  // Linked + time + agent bubbles.
  a.on_link_up(true);
  a.set_time(1766314800, 180);
  feed(a, Channel::UiState,
       "{\"screen\":\"idle\",\"avatar\":\"idle\",\"link\":\"linked\",\"battery\":74,\"fw\":\"0.1.0\","
       "\"clock\":{\"epoch\":1766314800,\"tzMin\":180},\"title\":\"Сегодня\"}");
  a.render(c, 2000);
  CHECK(counts_ink() > 2000);

  feed(a, Channel::Chat, "{\"t\":\"user\",\"text\":\"Закажи столик на вечер\"}");
  feed(a, Channel::Chat, "{\"t\":\"done\",\"text\":\"Столик на 20:00 подтверждён.\",\"source\":\"LOCAL\"}");
  feed(a, Channel::UiState, "{\"screen\":\"agent\",\"avatar\":\"thinking\",\"link\":\"linked\"}");
  a.render(c, 3000);
  CHECK(counts_ink() > 2000);

  feed(a, Channel::Sticker,
       "{\"id\":\"stk_1042\",\"type\":\"CALL_DRAFT\",\"title\":\"Позвонить в «Пряный»\","
       "\"subtitle\":\"Подтвердить бронь на 20:00\",\"confidence\":0.87,\"actions\":[\"accept\",\"decline\"]}");
  a.render(c, 4000);
  CHECK(counts_ink() > 2000);

  CallStateMsg cs;
  cs.state = kCallRinging;
  cs.caller = "Пряный";
  cs.summary = "Бронь на 20:00";
  feed_ctrl(a, encode_call_state(cs));
  a.render(c, 5000);
  CHECK(counts_ink() > 2000);
  cs.state = kCallActiveAgent;
  feed_ctrl(a, encode_call_state(cs));
  a.render(c, 6000);
  CHECK(counts_ink() > 2000);

  // Menu + about + RU.
  a.settings().lang = 1;
  feed(a, Channel::UiState, "{\"screen\":\"menu\",\"avatar\":\"idle\",\"link\":\"linked\"}");
  a.render(c, 7000);
  CHECK(counts_ink() > 2000);
  // Selection row + about screen render.
  dbl(a, kBtnTalk, 7100);  // whatever: exercise a gesture
  a.render(c, 8000);
  CHECK(counts_ink() > 2000);

  // Pairing overlay.
  a.begin_pairing(9000);
  a.render(c, 9100);
  CHECK(counts_ink() > 2000);
}

// ---------------------------------------------------------------------------
// Audit additions: framing edges, range checks, alert, mute, localization.

TEST("potsy framing: zero length, byte-by-byte, MTU cap and 2048 JSON") {
  CHECK_EQ(Framer::max_chunk(23), static_cast<size_t>(20));
  CHECK_EQ(Framer::max_chunk(247), static_cast<size_t>(244));
  CHECK_EQ(Framer::max_chunk(517), static_cast<size_t>(247));  // cap at 247
  CHECK_EQ(Framer::max_chunk(3), static_cast<size_t>(20));

  // A zero length is invalid: drop and resync; the next frame still parses.
  Framer rx(kCtrlCap);
  std::vector<uint8_t> frame;
  const uint8_t zero[4] = {0x00, 0x00, 0x01, 0x02};
  CHECK(!rx.feed(zero, sizeof(zero), frame));
  CHECK_EQ(rx.dropped(), static_cast<size_t>(1));
  const std::vector<uint8_t> ping = encode_ping();
  const uint8_t good[3] = {1, 0, kPing};
  CHECK(rx.feed(good, sizeof(good), frame));
  CHECK(frame == ping);

  // Byte-by-byte reassembly of a two-byte payload.
  Framer small(kCtrlCap);
  const std::vector<uint8_t> pong = encode_pong(0x11223344u);
  std::vector<uint8_t> wire = {5, 0};
  wire.insert(wire.end(), pong.begin(), pong.end());
  bool got = false;
  for (size_t i = 0; i < wire.size(); ++i) {
    got = small.feed(&wire[i], 1, frame);
    if (i + 1 < wire.size()) CHECK(!got);
  }
  CHECK(got);
  CHECK(frame == pong);

  // A full-size 2048-byte JSON payload round-trips at MTU 247 in chunks <= 244.
  std::vector<uint8_t> big(2048);
  for (size_t i = 0; i < big.size(); ++i) big[i] = static_cast<uint8_t>('a' + (i % 26));
  std::vector<std::vector<uint8_t>> chunks;
  CHECK(Framer::send(big.data(), big.size(), 247, [&chunks](const uint8_t* c, size_t n) {
    chunks.emplace_back(c, c + n);
    return true;
  }));
  CHECK_EQ(chunks.size(), static_cast<size_t>(9));  // 2050 / 244 = 8.4
  for (const auto& c : chunks) CHECK(c.size() <= static_cast<size_t>(244));
  Framer rx2(kJsonCap);
  std::vector<uint8_t> out_big;
  got = false;
  for (const auto& c : chunks) {
    CHECK(!got);
    got = rx2.feed(c.data(), c.size(), frame);
    if (got) out_big = frame;
  }
  CHECK(got);
  CHECK(out_big == big);

  // 242-byte payload + 2-byte length fills a 247-MTU notification exactly.
  std::vector<uint8_t> edge(242, 0x55);
  int n = 0;
  CHECK(Framer::send(edge.data(), edge.size(), 247, [&n](const uint8_t*, size_t) {
    ++n;
    return true;
  }));
  CHECK_EQ(n, 1);
  n = 0;
  std::vector<uint8_t> edge2(243, 0x55);
  CHECK(Framer::send(edge2.data(), edge2.size(), 247, [&n](const uint8_t*, size_t) {
    ++n;
    return true;
  }));
  CHECK_EQ(n, 2);
}

TEST("potsy ctrl: out-of-range enum args are rejected") {
  const std::vector<uint8_t> bad_call = {kCallState, 9, 0, 0, 0, 0, 0, 0};
  CHECK(!parse_ctrl(bad_call.data(), bad_call.size()).valid);
  const std::vector<uint8_t> bad_dir = {kCallState, kCallRinging, 2, 0, 0, 0, 0, 0};
  CHECK(!parse_ctrl(bad_dir.data(), bad_dir.size()).valid);
  const std::vector<uint8_t> bad_action = {kCallAction, 9};
  CHECK(!parse_ctrl(bad_action.data(), bad_action.size()).valid);
  const std::vector<uint8_t> bad_ptt = {kPttState, 3};
  CHECK(!parse_ctrl(bad_ptt.data(), bad_ptt.size()).valid);
  const std::vector<uint8_t> bad_ping = {kPing, 0};
  CHECK(!parse_ctrl(bad_ping.data(), bad_ping.size()).valid);
}

TEST("potsy pairing: accept sends PING; no-window link-up stays offline") {
  FakeStorage st;
  App a;
  a.attach_storage(&st);
  a.set_device_id(kDev);
  a.tick(1000);
  // Encrypted leg with neither a window nor a bond: no HELLO, stays offline.
  a.on_link_up(false);
  CHECK(a.take_out().empty());
  CHECK(a.link() == LinkState::Offline);

  a.begin_pairing(2000);
  a.on_link_up(false);
  auto out = a.take_out();
  CHECK(has_ctrl(out, kPairHello));
  CHECK(a.link() == LinkState::Pairing);

  const std::vector<uint8_t> accept = {kPairAccept, kDev[0], kDev[1], kDev[2], kDev[3], kDev[4], kDev[5]};
  feed_ctrl(a, accept);
  out = a.take_out();
  CHECK(a.bonded());
  CHECK(a.link() == LinkState::Linked);
  CHECK(has_ctrl(out, kPing));  // fresh session confirmed right away
  CHECK_EQ(st.kv["potsy_bonded"], std::string("1"));

  // Reconnect on the stored bond: PING, no HELLO, no code.
  App b;
  FakeStorage st2;
  st2.kv["potsy_bonded"] = "1";
  b.attach_storage(&st2);
  b.set_device_id(kDev);
  b.tick(1000);
  CHECK(b.bonded());
  b.on_link_up(true);
  out = b.take_out();
  CHECK(b.link() == LinkState::Linked);
  CHECK(has_ctrl(out, kPing));
  CHECK(!has_ctrl(out, kPairHello));
}

TEST("potsy alert: short chirp only on UI_STATE into call/stickers") {
  FakeStorage st;
  App a = linked_app(st);
  int alerts = 0;
  a.on_alert = [&alerts] { ++alerts; };
  feed(a, Channel::UiState, "{\"screen\":\"stickers\",\"avatar\":\"idle\",\"link\":\"linked\"}");
  CHECK_EQ(alerts, 1);
  // Same screen again: not a transition.
  feed(a, Channel::UiState, "{\"screen\":\"stickers\",\"avatar\":\"idle\",\"link\":\"linked\"}");
  CHECK_EQ(alerts, 1);
  feed(a, Channel::UiState, "{\"screen\":\"agent\",\"avatar\":\"thinking\",\"link\":\"linked\"}");
  CHECK_EQ(alerts, 1);
  feed(a, Channel::UiState, "{\"screen\":\"call\",\"avatar\":\"idle\",\"link\":\"linked\"}");
  CHECK_EQ(alerts, 2);
  feed(a, Channel::UiState, "{\"screen\":\"idle\",\"avatar\":\"idle\",\"link\":\"linked\"}");
  CHECK_EQ(alerts, 2);
}

TEST("potsy call: mute stops the mic, remote end cancels PTT") {
  FakeStorage st;
  App a = linked_app(st);
  CallStateMsg cs;
  cs.state = kCallRinging;
  cs.caller = "Пряный";
  feed_ctrl(a, encode_call_state(cs));
  cs.state = kCallActiveAgent;
  feed_ctrl(a, encode_call_state(cs));
  CHECK(a.call().phase == CallPhase::Active);
  a.take_out();

  // DOWN click mutes: hold TALK produces no PTT_STATE and no mic.
  tap(a, kBtnDown, 2000);
  CHECK(a.muted());
  CHECK(!a.mic_wanted());
  a.on_key(kBtnTalk, true, 3000);
  a.tick(3200);
  CHECK(!a.ptt_active());
  CHECK(!a.mic_wanted());
  auto out = a.take_out();
  CHECK(!has_ctrl(out, kPttState));
  a.on_key(kBtnTalk, false, 3300);
  a.tick(3400);
  CHECK(!has_ctrl(a.take_out(), kPttState));

  // Unmute, then hold PTT: START and mic on.
  tap(a, kBtnDown, 4000);
  CHECK(!a.muted());
  a.take_out();
  a.on_key(kBtnTalk, true, 5000);
  a.tick(5160);
  CHECK(a.ptt_active());
  CHECK(a.mic_wanted());
  out = a.take_out();
  CHECK(has_ctrl(out, kPttState));

  // Phone ends the call while held: PTT_CANCEL is sent and the hold stops.
  cs.state = kCallEnded;
  feed_ctrl(a, encode_call_state(cs));
  CHECK(!a.ptt_active());
  CHECK(!a.mic_wanted());
  CHECK(!a.muted());
  CHECK(a.call().phase == CallPhase::Ended);
  out = a.take_out();
  bool cancel = false;
  for (const auto& m : out)
    if (m.channel == Channel::Ctrl && m.data.size() == 2 && m.data[0] == kPttState &&
        m.data[1] == kPttCancel)
      cancel = true;
  CHECK(cancel);

  // Link drop also clears PTT and mute.
  a.on_key(kBtnTalk, true, 6000);
  a.tick(6100);
  a.on_link_down("test");
  CHECK(!a.ptt_active());
  CHECK(!a.muted());
}

TEST("potsy localization: stored RU re-seeds the offline demo, menu toggle too") {
  FakeStorage st;
  st.kv["potsy_lang"] = "1";
  App a;
  a.attach_storage(&st);
  a.tick(1000);
  CHECK_EQ(a.settings().lang, static_cast<uint8_t>(1));
  CHECK(!a.chat().empty());
  CHECK(a.chat()[0].text.find("Закажи") != std::string::npos);
  CHECK(!a.stickers().empty());
  CHECK(a.stickers()[0].title.find("Пряный") != std::string::npos);

  // Toggling the language in Menu item 2 re-seeds the demo in EN.
  a.on_gesture(kBtnUp, kClick, 2000);  // Idle -> Menu
  CHECK(a.screen() == Screen::Menu);
  tap(a, kBtnUp, 2100);      // 0 -> 5 (wrap)
  CHECK_EQ(a.menu_index(), static_cast<uint8_t>(5));
  tap(a, kBtnDown, 2600);    // 5 -> 0
  tap(a, kBtnDown, 3100);    // 0 -> 1
  tap(a, kBtnDown, 3600);    // 1 -> 2
  CHECK_EQ(a.menu_index(), static_cast<uint8_t>(2));
  tap(a, kBtnTalk, 4100);    // select language
  CHECK_EQ(a.settings().lang, static_cast<uint8_t>(0));
  CHECK(a.chat()[0].text.find("Book") != std::string::npos);
  CHECK_EQ(st.kv["potsy_lang"], std::string("0"));
}
