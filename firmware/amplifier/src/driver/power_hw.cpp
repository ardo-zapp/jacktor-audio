#include "power_hw.h"
#include "config.h"
#include "driver/gpio.h"
#include "driver/ledc.h"
#include "driver/uart.h"
#include "esp_timer.h"
#include "esp_attr.h"

#include "freertos/FreeRTOS.h"
static portMUX_TYPE edgeLock = portMUX_INITIALIZER_UNLOCKED;
static BtEdge edges[32];
static unsigned head, tail;

static void IRAM_ATTR onBtStatusIsr(void*) {
  portENTER_CRITICAL_ISR(&edgeLock);
  const bool high = gpio_get_level((gpio_num_t)BT_STATUS_PIN);
  edges[head++ % 32] = {uint32_t(esp_timer_get_time() / 1000ULL), high != bool(BT_STATUS_ACTIVE_LOW)};
  if (head - tail > 32) tail = head - 32;
  portEXIT_CRITICAL_ISR(&edgeLock);
}

bool powerHwPopEdge(BtEdge& edge) {
  portENTER_CRITICAL(&edgeLock);
  const bool available = tail != head;
  if (available) edge = edges[tail++ % 32];
  portEXIT_CRITICAL(&edgeLock);
  return available;
}

void powerHwResetEdges() {
  portENTER_CRITICAL(&edgeLock);
  tail = head;
  portEXIT_CRITICAL(&edgeLock);
}

void powerHwInit() {
  // Configure Output Relay and Enable Pins
  gpio_config_t out_conf = {};
  out_conf.intr_type = GPIO_INTR_DISABLE;
  out_conf.mode = GPIO_MODE_OUTPUT;
  out_conf.pin_bit_mask = (1ULL << PWR_LED_PIN) | (1ULL << BT_ENABLE_PIN);
  out_conf.pull_down_en = GPIO_PULLDOWN_DISABLE;
  out_conf.pull_up_en = GPIO_PULLUP_DISABLE;
  gpio_config(&out_conf);

  // Configure relay output pins cleanly in output mode (avoid readback mismatch on loaded pads).
  out_conf.mode = GPIO_MODE_OUTPUT;
  out_conf.pin_bit_mask = (1ULL << RELAY_SMPS_PIN) | (1ULL << SPEAKER_POWER_SWITCH_PIN);
  gpio_config(&out_conf);

  gpio_set_level((gpio_num_t)PWR_LED_PIN, PWR_LED_ACTIVE_HIGH ? 0 : 1);

  // Configure Fault Pins (SMPS & Speaker Protect)
  // SMPS_FAULT_PIN (GPIO 15) has internal pull-up enabled to prevent floating LOW on loud vibration/EMI
  gpio_config_t smps_fault_conf = {};
  smps_fault_conf.intr_type = GPIO_INTR_DISABLE;
  smps_fault_conf.mode = GPIO_MODE_INPUT;
  smps_fault_conf.pin_bit_mask = (1ULL << SMPS_FAULT_PIN);
  smps_fault_conf.pull_down_en = GPIO_PULLDOWN_DISABLE;
  smps_fault_conf.pull_up_en = GPIO_PULLUP_ENABLE;
  gpio_config(&smps_fault_conf);

  // SPK_PROTECT_LED_PIN (GPIO 35) is an input-only pin on ESP32 without internal pull-up.
  gpio_config_t spk_in_conf = {};
  spk_in_conf.intr_type = GPIO_INTR_DISABLE;
  spk_in_conf.mode = GPIO_MODE_INPUT;
  spk_in_conf.pin_bit_mask = (1ULL << SPK_PROTECT_LED_PIN);
  spk_in_conf.pull_down_en = GPIO_PULLDOWN_DISABLE;
  spk_in_conf.pull_up_en = GPIO_PULLUP_DISABLE;
  gpio_config(&spk_in_conf);

  // Configure BT Status Pin (GPIO 23) (Pull-down enabled to prevent floating HIGH)
  gpio_config_t bt_status_conf = {};
  bt_status_conf.intr_type = GPIO_INTR_ANYEDGE;
  bt_status_conf.mode = GPIO_MODE_INPUT;
  bt_status_conf.pin_bit_mask = (1ULL << BT_STATUS_PIN);
  bt_status_conf.pull_down_en = GPIO_PULLDOWN_ENABLE;
  bt_status_conf.pull_up_en = GPIO_PULLUP_DISABLE;
  gpio_config(&bt_status_conf);

  gpio_install_isr_service(0);
  gpio_isr_handler_add((gpio_num_t)BT_STATUS_PIN, onBtStatusIsr, NULL);
  powerHwResetEdges();

  // Configure QCC Power Detect Pin (GPIO 5) - Active HIGH (Pull-down enabled to prevent floating HIGH)
  gpio_config_t qcc_conf = {};
  qcc_conf.intr_type = GPIO_INTR_DISABLE;
  qcc_conf.mode = GPIO_MODE_INPUT;
  qcc_conf.pin_bit_mask = (1ULL << QCC_PWR_DETECT_PIN);
  qcc_conf.pull_down_en = GPIO_PULLDOWN_ENABLE;
  qcc_conf.pull_up_en = GPIO_PULLUP_DISABLE;
  gpio_config(&qcc_conf);

  // Configure LEDC Timer for Cooling Fan PWM
  ledc_timer_config_t ledc_timer = {};
  ledc_timer.speed_mode = LEDC_LOW_SPEED_MODE;
  ledc_timer.duty_resolution = LEDC_TIMER_10_BIT;
  ledc_timer.timer_num = LEDC_TIMER_0;
  ledc_timer.freq_hz = FAN_PWM_FREQ;
  ledc_timer.clk_cfg = LEDC_AUTO_CLK;
  ledc_timer_config(&ledc_timer);

  // Configure LEDC Channel for Cooling Fan PWM
  ledc_channel_config_t ledc_channel = {};
  ledc_channel.speed_mode = LEDC_LOW_SPEED_MODE;
  ledc_channel.channel = LEDC_CHANNEL_0;
  ledc_channel.timer_sel = LEDC_TIMER_0;
  ledc_channel.gpio_num = FAN_PWM_PIN;
  ledc_channel.duty = 0;
  ledc_channel.hpoint = 0;
  ledc_channel_config(&ledc_channel);

  // Ensure all power pins are off initially
  powerHwSetRelaySmps(false);
  powerHwSetRelayAudio(false);
  powerHwSetSpeakerPins(false);
  powerHwSetBtPins(false);
}

struct RelayOutput {
  gpio_num_t pin;
  bool activeHigh;
  bool requested = false;
  bool on = false;
  uint32_t requestedAtMs = 0;
  uint32_t onSinceMs = 0;
};

static RelayOutput s_smpsRelay{static_cast<gpio_num_t>(RELAY_SMPS_PIN), RELAY_SMPS_ACTIVE_HIGH};
static RelayOutput s_speakerRelay{static_cast<gpio_num_t>(SPEAKER_POWER_SWITCH_PIN), true};

static uint32_t relayMillis() {
  return static_cast<uint32_t>(esp_timer_get_time() / 1000ULL);
}

static void requestRelay(RelayOutput& relay, bool on) {
  if (!on) {
    relay.requested = false;
    relay.on = false;
    gpio_set_level(relay.pin, !relay.activeHigh);
  } else if (!relay.requested) {
    relay.requested = true;
    relay.requestedAtMs = relayMillis();
  }
}

static void activateRelay(RelayOutput& relay, uint32_t now) {
  if (!relay.requested || relay.on) return;
  const uint32_t elapsed = now - relay.requestedAtMs;
  if (elapsed < 80) return;

  // Prefer a quiet UART interval without delaying power-off or the control loop.
  if (elapsed < 380 &&
      ((uart_is_driver_installed(UART_NUM_0) && uart_wait_tx_done(UART_NUM_0, 0) != ESP_OK) ||
       (uart_is_driver_installed(UART_NUM_2) && uart_wait_tx_done(UART_NUM_2, 0) != ESP_OK))) return;

  if (gpio_set_level(relay.pin, relay.activeHigh) == ESP_OK) {
    relay.onSinceMs = relayMillis();
    relay.on = true;
  }
}

void powerHwTick() {
  const uint32_t now = relayMillis();
  activateRelay(s_smpsRelay, now);
  if (s_speakerRelay.requested && !s_speakerRelay.on && powerHwSmpsOn() && !powerHwReadSmpsFault()) {
    activateRelay(s_speakerRelay, now);
  }
}

void powerHwSetRelaySmps(bool on) { requestRelay(s_smpsRelay, on); }
bool powerHwSmpsOn() { return s_smpsRelay.on; }
uint32_t powerHwSmpsOnSince() { return s_smpsRelay.onSinceMs; }

void powerHwSetRelayAudio(bool on) {
  (void)on; // No audio input relay is wired on this board.
}

void powerHwSetSpeakerPins(bool on) { requestRelay(s_speakerRelay, on); }
bool powerHwSpeakerOn() { return s_speakerRelay.on; }
uint32_t powerHwSpeakerOnSince() { return s_speakerRelay.onSinceMs; }

void powerHwSetBtPins(bool enable) {
  gpio_set_level((gpio_num_t)BT_ENABLE_PIN, enable ? 1 : 0);
}

bool powerHwReadBtStatus() {
#if BT_STATUS_ACTIVE_LOW
  return gpio_get_level((gpio_num_t)BT_STATUS_PIN) == 0;
#else
  return gpio_get_level((gpio_num_t)BT_STATUS_PIN) == 1;
#endif
}

bool powerHwReadBtReady() {
  return gpio_get_level((gpio_num_t)QCC_PWR_DETECT_PIN) == 1;
}

void powerHwSetFanDuty(uint16_t duty) {
  static int32_t lastDuty = -1;
  if (duty != lastDuty) {
    if (duty > 1023) duty = 1023;
    ledc_set_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_0, duty);
    ledc_update_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_0);
    lastDuty = duty;
  }
}

uint16_t powerHwGetFanDuty() {
  return (uint16_t)ledc_get_duty(LEDC_LOW_SPEED_MODE, LEDC_CHANNEL_0);
}

bool powerHwReadSmpsFault() {
#if SMPS_FAULT_ACTIVE_LOW
  return gpio_get_level((gpio_num_t)SMPS_FAULT_PIN) == 0;
#else
  return gpio_get_level((gpio_num_t)SMPS_FAULT_PIN) == 1;
#endif
}

int powerHwReadSmpsFaultRaw() {
  return gpio_get_level((gpio_num_t)SMPS_FAULT_PIN);
}

bool powerHwReadSpkProtect() {
#if SPK_PROTECT_ACTIVE_HIGH
  return gpio_get_level((gpio_num_t)SPK_PROTECT_LED_PIN) == 1;
#else
  return gpio_get_level((gpio_num_t)SPK_PROTECT_LED_PIN) == 0;
#endif
}
