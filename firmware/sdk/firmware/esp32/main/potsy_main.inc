// Potsy Link device firmware for xiaozhi-cube-154 and zhengchen-154
// (docs/08_ESP32_S3_BLE_SPEC.md): screens, buttons, PTT audio and the Potsy
// Link BLE protocol. Included from main.cpp instead of the Hermes gadget app.
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "board.hpp"
#include "driver/gpio.h"
#include "esp_app_desc.h"
#include "esp_heap_caps.h"
#include "esp_log.h"
#include "esp_mac.h"
#include "esp_ota_ops.h"
#include "esp_partition.h"
#include "esp_random.h"
#include "esp_system.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "hg/canvas.hpp"
#include "hg/potsy_app.hpp"
#include "hg/potsy_link.hpp"
#include "hg/tones.hpp"
#include "nvs_flash.h"
#include "opus.h"
#include "potsy_glue.hpp"
#include "port.hpp"
#include "port_potsy_ble.hpp"

namespace potsy_fw {

using namespace hg::potsy;

static const char* TAG = "potsy";

hgp::NvsStorage g_storage;
hgp::SpiDisplay g_display;
hgp::I2sMic g_mic;
hgp::I2sSpeaker g_speaker;
hgp::OpusSpeakerDecoder g_opus;
hgp::LatchPower g_power;
hgp::PotsyBle g_ble;
App g_app;

uint32_t now_ms() { return static_cast<uint32_t>(esp_timer_get_time() / 1000); }

// ---- Buttons ---------------------------------------------------------------

struct ButtonPin {
  int gpio = -1;
  bool raw = false;      // last debounced level: true = pressed (active low)
  uint32_t changed = 0;  // when the raw level last changed
};

ButtonPin g_btn[3];

void buttons_begin(const hgp::ButtonConfig& b) {
  const int pins[3] = {b.talk, b.up, b.down};
  for (int i = 0; i < 3; ++i) {
    g_btn[i].gpio = pins[i];
    if (pins[i] < 0) continue;
    gpio_config_t cfg{};
    cfg.pin_bit_mask = 1ULL << pins[i];
    cfg.mode = GPIO_MODE_INPUT;
    cfg.pull_up_en = GPIO_PULLUP_ENABLE;
    cfg.pull_down_en = GPIO_PULLDOWN_DISABLE;
    cfg.intr_type = GPIO_INTR_DISABLE;
    gpio_config(&cfg);
    g_btn[i].raw = gpio_get_level(static_cast<gpio_num_t>(pins[i])) == 0;
    g_btn[i].changed = now_ms();
  }
}

void buttons_poll(uint32_t now) {
  for (int i = 0; i < 3; ++i) {
    if (g_btn[i].gpio < 0) continue;
    const bool down = gpio_get_level(static_cast<gpio_num_t>(g_btn[i].gpio)) == 0;
    if (down == g_btn[i].raw) continue;
    if (now - g_btn[i].changed < 25) continue;  // debounce
    g_btn[i].raw = down;
    g_btn[i].changed = now;
    g_app.on_key(static_cast<uint8_t>(i), down, now);
  }
}

// ---- Opus uplink -----------------------------------------------------------

::OpusEncoder* g_enc = nullptr;
int16_t g_pcm_acc[kOpusFrameSamples];
size_t g_pcm_n = 0;
bool g_mic_on = false;

bool encoder_begin() {
  int err = 0;
  g_enc = opus_encoder_create(static_cast<opus_int32>(kOpusRate), 1, OPUS_APPLICATION_VOIP, &err);
  if (!g_enc || err != OPUS_OK) {
    ESP_LOGE(TAG, "opus encoder create failed: %d", err);
    g_enc = nullptr;
    return false;
  }
  opus_encoder_ctl(g_enc, OPUS_SET_BITRATE(28000));  // 24-32 kbit/s VBR
  opus_encoder_ctl(g_enc, OPUS_SET_VBR(1));
  opus_encoder_ctl(g_enc, OPUS_SET_COMPLEXITY(5));
  opus_encoder_ctl(g_enc, OPUS_SET_SIGNAL(OPUS_SIGNAL_VOICE));
  opus_encoder_ctl(g_enc, OPUS_SET_PACKET_LOSS_PERC(10));
  return true;
}

void on_mic_samples(const int16_t* pcm, size_t n) {
  if (!g_enc || !g_mic_on || !g_app.mic_wanted()) return;
  size_t off = 0;
  while (off < n) {
    const size_t take = kOpusFrameSamples - g_pcm_n < n - off ? kOpusFrameSamples - g_pcm_n : n - off;
    memcpy(g_pcm_acc + g_pcm_n, pcm + off, take * sizeof(int16_t));
    g_pcm_n += take;
    off += take;
    if (g_pcm_n == kOpusFrameSamples) {
      uint8_t packet[256];
      const int bytes = opus_encode(g_enc, g_pcm_acc, static_cast<int>(kOpusFrameSamples), packet,
                                    static_cast<opus_int32>(sizeof(packet)));
      if (bytes > 0 && g_ble.send(Channel::AudioUp, packet, static_cast<size_t>(bytes))) g_app.note_tx();
      g_pcm_n = 0;
    }
  }
}

// ---- Inbound audio ---------------------------------------------------------

void on_audio(const uint8_t* packet, size_t len) {
  g_app.on_audio_down(packet, len);
  int16_t pcm[2880];  // up to 120 ms at 24 kHz
  const int n = g_opus.decode(packet, len, pcm, 2880);
  if (n > 0) g_speaker.write(pcm, static_cast<size_t>(n));
}

// ---- Device status ---------------------------------------------------------

void update_status(uint32_t now, bool force) {
  static uint32_t last = 0;
  if (!force && now - last < 1000) return;
  last = now;
  DeviceStatus st = g_app.device_status();
  uint8_t mac[6] = {0};
  esp_read_mac(mac, ESP_MAC_BT);
  char mac_str[18];
  snprintf(mac_str, sizeof(mac_str), "%02X:%02X:%02X:%02X:%02X:%02X", mac[0], mac[1], mac[2], mac[3],
           mac[4], mac[5]);
  st.mac = mac_str;
  st.free_heap = static_cast<uint32_t>(esp_get_free_heap_size());
  st.mtu = g_ble.mtu();
  if (auto p = g_power.read()) {
    if (p->battery_percent) st.battery_pct = *p->battery_percent;
    if (p->battery_mv) st.battery_mv = *p->battery_mv;
    if (p->charging) st.charging = *p->charging;
  }
  g_app.set_device_status(st);
}

void init_nvs() {
  esp_err_t err = nvs_flash_init();
  if (err == ESP_ERR_NVS_NO_FREE_PAGES || err == ESP_ERR_NVS_NEW_VERSION_FOUND) {
    ESP_ERROR_CHECK(nvs_flash_erase());
    err = nvs_flash_init();
  }
  ESP_ERROR_CHECK(err);
}

void run() {
  init_nvs();
  const hgp::BoardConfig& board = hgp::board_config();
  hgp::events::init();
  if (!g_storage.begin()) ESP_LOGE(TAG, "NVS storage failed: settings stay in RAM");
  potsy_glue::set_storage(&g_storage);
  g_app.set_mascot([](hg::Canvas& c, int cx, int top_y, int avail_h, uint32_t now_ms, bool talking,
                      bool listening) {
    potsy_glue::draw_hero(c, cx, top_y, avail_h, now_ms, talking, 0, listening);
  });
  const esp_app_desc_t* desc = esp_app_get_description();
  ESP_LOGI(TAG, "Potsy %s on %s", desc ? desc->version : kFirmwareVersion, board.name);

  const bool latch = board.latch_power.enabled && g_power.begin(board.latch_power);
  if (!latch) ESP_LOGW(TAG, "no power latch on this board");

  if (board.lcd.enabled && g_display.begin(board.lcd, nullptr)) {
    g_app.attach_storage(&g_storage);
  } else {
    ESP_LOGE(TAG, "display did not start");
    g_app.attach_storage(&g_storage);
  }
  if (board.mic.enabled && !g_mic.begin(board.mic)) ESP_LOGE(TAG, "microphone did not start");
  if (board.speaker.enabled && g_speaker.begin(board.speaker)) {
    g_speaker.begin(kSpeakerRate);
  } else {
    ESP_LOGW(TAG, "speaker did not start");
  }
  if (!g_opus.begin(kSpeakerRate)) ESP_LOGE(TAG, "opus decoder did not start");
  encoder_begin();
  buttons_begin(board.buttons);

  // Identity: deviceId = 6 bytes from the eFuse MAC; the RNG feeds the pairing code.
  uint8_t mac[6] = {0};
  esp_read_mac(mac, ESP_MAC_BT);
  uint8_t device_id[6] = {0};
  device_id_from_mac(mac, device_id);
  g_app.set_device_id(device_id);
  g_app.set_random([](uint8_t* out, size_t n) { esp_fill_random(out, n); });

  // OTA_CTRL info: the alternate slot's free size and the running slot's label.
  const esp_partition_t* running = esp_ota_get_running_partition();
  const esp_partition_t* next = esp_ota_get_next_update_partition(nullptr);
  g_app.set_ota_info(next ? next->size : 0, running ? running->label : "ota_0");
  g_app.on_reboot = [] { esp_restart(); };
  g_app.on_forget_bond = [] { g_ble.forget(); };
  g_app.on_pair_reject = [] { g_ble.reject_pairing(); };
  g_app.on_alert = [] {
    static const hg::Tone kAlert[] = {{880, 70, 30, 8000}, {1320, 90, 0, 8000}};
    const std::vector<int16_t> pcm = hg::synth_tones(kAlert, 2, kSpeakerRate, 0);
    g_speaker.write(pcm.data(), pcm.size());
  };
  g_app.device_status().board = board.name;

  g_ble.begin(g_storage);
  g_ble.on_up = [] { g_app.on_link_up(g_app.bonded() && !g_app.pairing_active()); };
  g_ble.on_down = [](const char* why) {
    ESP_LOGW(TAG, "ble down: %s", why);
    g_app.on_link_down(why);
  };
  g_ble.on_bond_lost = [] { g_app.set_bonded(false); };
  g_ble.on_ctrl = [](const uint8_t* p, size_t n) { g_app.on_ctrl(p, n); };
  g_ble.on_json = [](Channel ch, std::string_view text) { g_app.on_json(ch, text); };
  g_ble.on_audio = on_audio;

  update_status(now_ms(), true);

  uint32_t last_render = 0;
  uint8_t last_bl = 255;
  uint8_t last_vol = 255;
  bool screen_was_on = true;

  for (;;) {
    const uint32_t now = now_ms();
    // 1. Event queue (mic chunks, BLE host notices): wait up to 10 ms.
    hgp::Event ev{};
    if (hgp::events::receive(ev, pdMS_TO_TICKS(10))) {
      switch (ev.type) {
        case hgp::EventType::Mic:
          on_mic_samples(reinterpret_cast<const int16_t*>(ev.data), ev.len / sizeof(int16_t));
          break;
        case hgp::EventType::CopotsLink:
          if (ev.data && ev.len == sizeof(hgp::PotsyLinkEvent)) {
            hgp::PotsyLinkEvent e{};
            memcpy(&e, ev.data, sizeof(e));
            g_ble.on_link_event(e);
          }
          break;
        case hgp::EventType::CopotsRx:
          g_ble.on_rx(ev.data, ev.len);
          break;
        default:
          break;
      }
      hgp::events::release(ev);
    }

    // 2. Application and BLE state machines.
    g_app.tick(now);
    g_ble.set_bonded(g_app.bonded());
    if (g_app.pairing_active() && !g_ble.pairing_active()) {
      const std::string& code = g_app.pair_code();
      uint32_t passkey = 0;
      for (char c : code) passkey = passkey * 10 + static_cast<uint32_t>(c - '0');
      g_ble.open_pairing(now, passkey, code);
    } else if (!g_app.pairing_active() && g_ble.pairing_active()) {
      g_ble.cancel_pairing();
    }
    g_ble.tick(now);

    // 3. Outbound messages from the App to the phone. App already counted them
    // (note_tx at queue time); the port only reports acceptance here.
    for (const OutMsg& m : g_app.take_out()) {
      g_ble.send(m.channel, m.data.data(), m.data.size());
    }

    // 4. Microphone ownership: PTT or an active call (mic_wanted covers both).
    const bool want_mic = g_app.mic_wanted();
    if (want_mic != g_mic_on) {
      g_mic_on = want_mic;
      g_pcm_n = 0;
      if (want_mic) {
        if (!g_mic.start(kOpusRate)) ESP_LOGW(TAG, "microphone start failed");
      } else {
        g_mic.stop();
      }
    }

    // 5. Buttons.
    buttons_poll(now);

    // 6. Display: backlight follows the App's power state; repaint on dirty or
    // once every 125 ms for the mascot animation.
    const uint8_t bl = g_app.backlight_percent();
    if (bl != last_bl) {
      last_bl = bl;
      g_display.set_backlight(bl);
    }
    const uint8_t vol = g_app.settings().speaker_percent();
    if (vol != last_vol) {
      last_vol = vol;
      g_speaker.set_volume(vol);
    }
    const bool screen_on = g_app.screen_on();
    if (screen_on && (g_app.dirty() || now - last_render >= 125)) {
      hg::DisplayInfo info = g_display.info();
      if (info.width && info.height && g_display.framebuffer()) {
        hg::Canvas canvas(g_display.framebuffer(), info.width, info.height, info.swap_bytes);
        g_app.render(canvas, now);
        g_display.flush(0, info.height);
      }
      last_render = now;
    } else if (!screen_on && screen_was_on) {
      // Last frame before sleep: repaint once so the screen does not stay stale.
      last_render = now;
    }
    screen_was_on = screen_on;

    // 7. Status (battery, heap, MTU) once a second.
    update_status(now, false);
  }
}

}  // namespace potsy_fw

extern "C" void app_main(void) { potsy_fw::run(); }
