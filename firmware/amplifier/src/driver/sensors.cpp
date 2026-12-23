#include "status_lock.h"
#include "sensors.h"
#include "config.h"
#include "analyzer.h"
#include "state.h"
#include "comms.h"
#include <ads111x.h>
#include "esp_log.h"
#include "onewire_bus.h"
#include "onewire_cmd.h"
#include "ds18b20.h"
#include "ds3231.h"

#include <cstring>
#include <cmath>
#include <cstdio>
#include <ctime>
#include <sys/time.h>
#include "driver/gpio.h"
#include "driver/rtc_io.h"
#include "soc/rtc_io_struct.h"
#include "i2cdev.h"
#include "driver/i2c_master.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/portmacro.h"
#include "freertos/task.h"
#include "freertos/queue.h"
#include <atomic>
#include <vector>

static onewire_bus_handle_t ds18b20_bus = NULL;

struct TempSensorSlot {
  ds18b20_device_handle_t handle = nullptr;
  uint64_t rom = 0;
};

struct TempReading {
  uint64_t rom = 0;
  float celsius = NAN;
  uint32_t sampledAtMs = 0;
  bool bound = false;
};

struct TempAssignments {
  uint64_t roms[TEMP_ROLE_COUNT];
};

static TempSensorSlot s_tempSlots[TEMP_ROLE_COUNT];
static TempReading s_tempReadings[TEMP_ROLE_COUNT];
static portMUX_TYPE s_tempReadingLock = portMUX_INITIALIZER_UNLOCKED;
static QueueHandle_t s_tempRebindQueue = nullptr;
static QueueHandle_t s_tempScanResults = nullptr;
static std::atomic<uint32_t> s_tempScanPending{0};
static bool s_tempWorkerReady = false;

static TempAssignments tempAssignments() {
  TempAssignments assignments{};
  for (int role = 0; role < TEMP_ROLE_COUNT; ++role) assignments.roms[role] = stateGetTempRom(role);
  return assignments;
}

static void publishTemperature(uint8_t role, float value, uint32_t now) {
  const auto& slot = s_tempSlots[role];
  portENTER_CRITICAL(&s_tempReadingLock);
  s_tempReadings[role] = {slot.rom, value, now, slot.handle != nullptr};
  portEXIT_CRITICAL(&s_tempReadingLock);
}

static TempReading readTemperature(uint8_t role) {
  portENTER_CRITICAL(&s_tempReadingLock);
  const TempReading reading = s_tempReadings[role];
  portEXIT_CRITICAL(&s_tempReadingLock);
  if (reading.rom != stateGetTempRom(role)) return {};
  return reading;
}

static inline float adcToRealVolt(float vAdc, float r1, float r2) {
  return vAdc * ((r1 + r2) / r2);
}


static constexpr uint32_t TEMP_PERIOD_MS = 1000;
static constexpr uint32_t TEMP_CONVERSION_MS = 800;
static constexpr uint32_t TEMP_SAMPLE_TTL_MS = 6000;
static constexpr uint8_t TEMP_MAX_CONSECUTIVE_FAILS = 4;
static constexpr uint32_t VOLTAGE_SAMPLE_TTL_MS = 500;
static uint8_t s_tempFailCount[TEMP_ROLE_COUNT] = {};
static constexpr uint8_t DS18B20_CONVERT_TEMP = 0x44;
static VoltageSample s_voltages[4] = {
    {NAN, 0, VoltageSampleStatus::Busy}, {NAN, 0, VoltageSampleStatus::Busy},
    {NAN, 0, VoltageSampleStatus::Busy}, {NAN, 0, VoltageSampleStatus::Busy},
};
static bool s_tempConverting = false;
static uint32_t s_tempStartedAtMs = 0;
static uint8_t s_tempReadRole = TEMP_ROLE_COUNT;

static uint32_t sensorMillis() {
  return static_cast<uint32_t>(esp_timer_get_time() / 1000ULL);
}

static bool rtcReady = false;
static bool s_rtcColdBootDetected = false;
static volatile bool rtcHwSqwOccurred = false;
static volatile uint32_t s_hwSqwLastUs = 0;
static volatile uint32_t s_hwSqwPeriodUs = 0;
static volatile uint32_t s_hwSqwPulseCount = 0;
static time_t s_sqwEpoch = 0;
static uint32_t s_sqwTickCounter = 0;
static volatile uint32_t s_lastSqwTickMs = 0;
static float rtcTempC = NAN;

static void IRAM_ATTR onRtcSqwIsr(void* arg) {
  uint32_t now_us = (uint32_t)esp_timer_get_time();
  if (s_hwSqwLastUs > 0) {
    uint32_t diff_us = now_us - s_hwSqwLastUs;
    if (diff_us < 800000ULL) {
      return; // Debounce EMI / false edge glitch (< 800 ms)
    }
    s_hwSqwPeriodUs = diff_us;
  }
  s_hwSqwLastUs = now_us;
  s_hwSqwPulseCount = s_hwSqwPulseCount + 1;
  s_lastSqwTickMs = (uint32_t)(now_us / 1000ULL);
  rtcHwSqwOccurred = true;
}

static i2c_dev_t ads_dev;
static bool ads_ready = false;
static bool ads_desc_valid = false;

static bool ads1115Init() {
    ads_ready = false;
    // Release the previous descriptor (mutex + bus device handle) before re-init.
    if (ads_desc_valid) {
        ads111x_free_desc(&ads_dev);
        ads_desc_valid = false;
    }
    memset(&ads_dev, 0, sizeof(i2c_dev_t));
    esp_err_t err = ads111x_init_desc(&ads_dev, ADS_I2C_ADDR, I2C_NUM_0, (gpio_num_t)I2C_SDA, (gpio_num_t)I2C_SCL);
    if (err != ESP_OK) return false;
    ads_desc_valid = true;

    ads_dev.cfg.scl_pullup_en = GPIO_PULLUP_ENABLE;
    ads_dev.cfg.sda_pullup_en = GPIO_PULLUP_ENABLE;

    // Non-intrusive probe: check if ADS1115 is physically present on I2C
    if (i2c_dev_probe(&ads_dev, I2C_DEV_WRITE) != ESP_OK) {
        ads111x_free_desc(&ads_dev);
        ads_desc_valid = false;
        return false;
    }

    if (ads111x_set_gain(&ads_dev, ADS111X_GAIN_6V144) != ESP_OK) return false;
    if (ads111x_set_mode(&ads_dev, ADS111X_MODE_SINGLE_SHOT) != ESP_OK) return false;
    if (ads111x_set_data_rate(&ads_dev, ADS111X_DATA_RATE_128) != ESP_OK) return false;

    ads_ready = true;
    return true;
}

static VoltageSample ads1115ReadVolts(uint8_t channel) {
  const uint32_t ts = sensorMillis();
  bool busy = false;
  if (ads111x_is_busy(&ads_dev, &busy) != ESP_OK) {
    return {NAN, ts, VoltageSampleStatus::I2cError};
  }
  if (busy) return {NAN, ts, VoltageSampleStatus::Busy};

  int16_t raw = 0;
  if (ads111x_get_value(&ads_dev, &raw) != ESP_OK) {
    return {NAN, ts, VoltageSampleStatus::I2cError};
  }

  // ADS111X_GAIN_6V144: FSR = +/-6.144V, 16-bit signed => 6.144f / 32768.0f = 0.0001875f V/LSB
  constexpr float kLsbVolts = 6.144f / 32768.0f;
  const float adcVolts = (raw > 0 ? raw : 0) * kLsbVolts;
  float volts = adcVolts;
  if (channel == ADS_CHANNEL_SMPS) {
    volts = adcToRealVolt(adcVolts, R1_OHMS, R2_OHMS) * SMPS_VOLT_CAL_SCALE;
  } else if (channel == ADS_CHANNEL_STBY) {
    volts = adcToRealVolt(adcVolts, R1_STBY_OHMS, R2_STBY_OHMS) + stateStbyOffset();
    if (volts < 0.0f) volts = 0.0f;
  } else if (channel == ADS_CHANNEL_ESP32) {
    volts = adcToRealVolt(adcVolts, R1_ESP32_OHMS, R2_ESP32_OHMS);
  }
  return {volts, ts, VoltageSampleStatus::Valid};
}

static void ads1115Tick(uint32_t /*now*/) {
  static constexpr ads111x_mux_t muxes[] = {
      ADS111X_MUX_0_GND, ADS111X_MUX_1_GND, ADS111X_MUX_2_GND, ADS111X_MUX_3_GND,
  };
  static uint8_t channel = 0;
  static uint8_t failures = 0;
  static bool converting = false;
  static uint32_t startedAtMs = 0;
  static uint32_t lastRecoveryMs = 0;
  const uint32_t now = sensorMillis();
  if (!ads_ready) {
    if (now - lastRecoveryMs < 2000) return;
    lastRecoveryMs = now;
    if (!ads1115Init()) return;
    failures = 0;
    converting = false;
  }

  VoltageSample sample{NAN, now, VoltageSampleStatus::I2cError};
  if (converting) {
    // 128 SPS conversion takes ~7.8 ms; wait at least 10 ms before polling busy flag.
    if (now - startedAtMs < 10) return;
    sample = ads1115ReadVolts(channel);
    if (sample.status == VoltageSampleStatus::Busy && now - startedAtMs < 35) return;
  } else {
    if (now - startedAtMs < 50) return;
    startedAtMs = now;
    if (ads111x_set_gain(&ads_dev, ADS111X_GAIN_6V144) == ESP_OK &&
        ads111x_set_input_mux(&ads_dev, muxes[channel]) == ESP_OK &&
        ads111x_start_conversion(&ads_dev) == ESP_OK) {
      startedAtMs = sensorMillis();
      converting = true;
      return;
    }
  }

  converting = false;
  s_voltages[channel] = sample;
  channel = (channel + 1) % 4;
  if (sample.status == VoltageSampleStatus::Valid) {
    failures = 0;
  } else if (++failures >= 5) {
    ads_ready = false;
    lastRecoveryMs = now;
  }
}

static uint8_t s_scanAddress = 0;
static uint32_t s_scanLastProbeMs = 0;

bool sensorsStartI2cScan() {
  if (s_scanAddress != 0) return false;
  s_scanAddress = 0x08;
  return true;
}

static void i2cScanTick(uint32_t now) {
  if (s_scanAddress == 0 || now - s_scanLastProbeMs < 5) return;
  s_scanLastProbeMs = now;
  i2c_master_bus_handle_t bus = nullptr;
  void* handle = nullptr;
  if (i2cdev_get_shared_handle(I2C_NUM_0, &handle) == ESP_OK) {
    bus = static_cast<i2c_master_bus_handle_t>(handle);
  }
  if (!bus) {
    s_scanAddress = 0;
    commsLog("warn", "I2C scan: bus unavailable");
    return;
  }

  // Probe one non-reserved address per turn and leave time for control and sampling.
  if (i2c_master_probe(bus, s_scanAddress, 2) == ESP_OK) {
    char message[32];
    snprintf(message, sizeof(message), "I2C device found: 0x%02X", s_scanAddress);
    commsLog("info", message);
  }
  if (++s_scanAddress > 0x77) {
    s_scanAddress = 0;
    commsLog("info", "I2C scan complete");
  }
}

static i2c_dev_t rtc_dev;
static bool rtc_desc_valid = false;

static bool ds3231Init() {
  if (rtc_desc_valid) {
      ds3231_free_desc(&rtc_dev);
      rtc_desc_valid = false;
  }
  memset(&rtc_dev, 0, sizeof(i2c_dev_t));
  if (ds3231_init_desc(&rtc_dev, I2C_NUM_0, (gpio_num_t)I2C_SDA, (gpio_num_t)I2C_SCL) != ESP_OK) {
      return false;
  }
  rtc_desc_valid = true;
  rtc_dev.cfg.sda_pullup_en = GPIO_PULLUP_ENABLE;
  rtc_dev.cfg.scl_pullup_en = GPIO_PULLUP_ENABLE;

  // Probe hardware presence on I2C bus before claiming ready
  if (i2c_dev_probe(&rtc_dev, I2C_DEV_WRITE) != ESP_OK) {
      ds3231_free_desc(&rtc_dev);
      rtc_desc_valid = false;
      return false;
  }
  bool osf = false;
  if (ds3231_get_oscillator_stop_flag(&rtc_dev, &osf) == ESP_OK && osf) {
      commsLog("warn", "ds3231_oscillator_stopped_time_invalid");
  }
  return true;
}

static float ds3231ReadTemp() {
  if (!rtcReady || !rtc_desc_valid) return NAN;
  float t = 0.0f;
  if (ds3231_get_temp_float(&rtc_dev, &t) == ESP_OK) return t;
  static uint8_t rtcTempFailures = 0;
  if (++rtcTempFailures >= 3) {
      rtcReady = false;
  }
  return NAN;
}

static bool ds3231GetTime(uint8_t &sec, uint8_t &min, uint8_t &hour, uint8_t &day, uint8_t &month, uint16_t &year) {
  if (!rtcReady || !rtc_desc_valid) return false;
  struct tm t;
  if (ds3231_get_time(&rtc_dev, &t) == ESP_OK) {
      sec = t.tm_sec; min = t.tm_min; hour = t.tm_hour;
      day = t.tm_mday; month = t.tm_mon + 1; year = t.tm_year + 1900;
      return true;
  }
  static uint8_t rtcTimeFailures = 0;
  if (++rtcTimeFailures >= 3) {
      rtcReady = false;
  }
  return false;
}

static bool ds3231SetTime(uint8_t sec, uint8_t min, uint8_t hour, uint8_t day, uint8_t month, uint16_t year) {
  if (!rtcReady || !rtc_desc_valid) return false;
  struct tm t = {};
  t.tm_sec = sec; t.tm_min = min; t.tm_hour = hour;
  t.tm_mday = day; t.tm_mon = month - 1; t.tm_year = year >= 1900 ? year - 1900 : year;
  if (ds3231_set_time(&rtc_dev, &t) != ESP_OK) return false;
  ds3231_clear_oscillator_stop_flag(&rtc_dev);
  return true;
}

static void syncSystemTimeFromRtc() {
  if (!rtcReady || !rtc_desc_valid) return;
  uint8_t sec = 0, min = 0, hour = 0, day = 0, month = 0;
  uint16_t year = 0;
  if (ds3231GetTime(sec, min, hour, day, month, year)) {
    struct tm tm_val = {};
    tm_val.tm_sec = sec;
    tm_val.tm_min = min;
    tm_val.tm_hour = hour;
    tm_val.tm_mday = day;
    tm_val.tm_mon = month - 1;
    tm_val.tm_year = year >= 1900 ? year - 1900 : year;
    time_t t_epoch = mktime(&tm_val);
    if (t_epoch > 0) {
      s_sqwEpoch = t_epoch;
      struct timeval tv = { .tv_sec = t_epoch, .tv_usec = 0 };
      settimeofday(&tv, NULL);
    }
  }
}

static void sensorsBindDevices(TempAssignments assignments, bool assignDefault = false) {
  if (!ds18b20_bus) return;

  s_tempConverting = false;
  s_tempReadRole = TEMP_ROLE_COUNT;
  for (int r = 0; r < TEMP_ROLE_COUNT; r++) {
    if (s_tempSlots[r].handle) {
      ds18b20_del_device(s_tempSlots[r].handle);
      s_tempSlots[r].handle = NULL;
    }
    s_tempSlots[r].rom = assignments.roms[r];
    s_tempFailCount[r] = 0;
    publishTemperature(r, NAN, 0);
  }

  onewire_device_iter_handle_t iter = NULL;
  if (onewire_new_device_iter(ds18b20_bus, &iter) == ESP_OK) {
    onewire_device_t dev;
    std::vector<onewire_device_t> foundDevices;
    while (onewire_device_iter_get_next(iter, &dev) == ESP_OK) {
      foundDevices.push_back(dev);
    }
    onewire_del_device_iter(iter);

    // Auto-assignment: If Class AB has no assigned ROM (0), assign first detected sensor!
    if (assignDefault && s_tempSlots[TEMP_ROLE_CLASS_AB].rom == 0 && !foundDevices.empty()) {
      s_tempSlots[TEMP_ROLE_CLASS_AB].rom = foundDevices[0].address;
      stateSetTempRom((uint8_t)TEMP_ROLE_CLASS_AB, foundDevices[0].address);
      char romHex[24];
      snprintf(romHex, sizeof(romHex), "%016llX", (unsigned long long)foundDevices[0].address);
      commsLog("info", (std::string("Auto-assigned DS18B20 1-Wire sensor to Class AB: 0x") + romHex).c_str());
    }

    // Bind handles to matching ROM addresses
    for (const auto& fdev : foundDevices) {
      for (int r = 0; r < TEMP_ROLE_COUNT; r++) {
        if (s_tempSlots[r].rom != 0 && s_tempSlots[r].rom == fdev.address && !s_tempSlots[r].handle) {
          ds18b20_config_t ds_cfg = {};
          if (ds18b20_new_device_from_enumeration((onewire_device_t*)&fdev, &ds_cfg, &s_tempSlots[r].handle) == ESP_OK) {
            ds18b20_set_resolution(s_tempSlots[r].handle, DS18B20_RESOLUTION_12B);
            publishTemperature(r, NAN, 0);
          }
        }
      }
    }
  }
}

static size_t sensorsScan1WireBus(TempSensorDeviceInfo* outList, size_t maxCount) {
  if (!ds18b20_bus || !outList || maxCount == 0) return 0;

  size_t count = 0;
  onewire_device_iter_handle_t iter = NULL;
  if (onewire_new_device_iter(ds18b20_bus, &iter) == ESP_OK) {
    onewire_device_t dev;
    while (count < maxCount && onewire_device_iter_get_next(iter, &dev) == ESP_OK) {
      outList[count].rom = dev.address;
      outList[count].tempC = NAN;
      outList[count].role = -1;
      outList[count].online = true;

      for (int r = 0; r < TEMP_ROLE_COUNT; r++) {
        if (s_tempSlots[r].rom == dev.address) {
          outList[count].role = r;
          break;
        }
      }

      ds18b20_config_t ds_cfg = {};
      ds18b20_device_handle_t tempDev = NULL;
      if (ds18b20_new_device_from_enumeration(&dev, &ds_cfg, &tempDev) == ESP_OK) {
        float t = NAN;
        if (ds18b20_get_temperature(tempDev, &t) == ESP_OK && t != 85.0f && t > -40.0f && t < 125.0f) {
          outList[count].tempC = t;
        }
        ds18b20_del_device(tempDev);
      }
      count++;
    }
    onewire_del_device_iter(iter);
  }
  return count;
}

bool sensorsAssignTempRom(TempSensorRole role, uint64_t rom) {
  if ((int)role < 0 || (int)role >= TEMP_ROLE_COUNT) return false;
  if (stateSetTempRom(role, rom) != ESP_OK) return false;
  if (s_tempWorkerReady) {
    const auto assignments = tempAssignments();
    xQueueOverwrite(s_tempRebindQueue, &assignments);
  }
  return true;
}

bool sensorsSwapTempRoles(TempSensorRole roleA, TempSensorRole roleB) {
  if ((int)roleA < 0 || (int)roleA >= TEMP_ROLE_COUNT) return false;
  if ((int)roleB < 0 || (int)roleB >= TEMP_ROLE_COUNT) return false;
  if (stateSetTempRom(roleA, 0, roleB) != ESP_OK) return false;
  if (s_tempWorkerReady) {
    const auto assignments = tempAssignments();
    xQueueOverwrite(s_tempRebindQueue, &assignments);
  }
  return true;
}

static void temperatureWorker(void*);

void sensorsInit() {
  esp_log_level_set("ds18b20", ESP_LOG_NONE);
  esp_log_level_set("onewire_bus", ESP_LOG_NONE);
  esp_log_level_set("i2cdev", ESP_LOG_NONE);
  esp_log_level_set("i2c", ESP_LOG_NONE);
  esp_log_level_set("i2c.master", ESP_LOG_NONE);

  onewire_bus_config_t bus_config = {};
  bus_config.bus_gpio_num = (gpio_num_t)DS18B20_PIN;
  onewire_bus_rmt_config_t rmt_fallback_config = {};
  rmt_fallback_config.max_rx_bytes = 10;

  if (onewire_new_bus_rmt(&bus_config, &rmt_fallback_config, &ds18b20_bus) == ESP_OK) {
      sensorsBindDevices(tempAssignments(), true);
  }

  s_tempRebindQueue = xQueueCreate(1, sizeof(TempAssignments));
  s_tempScanResults = xQueueCreate(1, sizeof(TempSensorScanResult));
  if (s_tempRebindQueue && s_tempScanResults) {
    s_tempWorkerReady = xTaskCreate(temperatureWorker, "temperature", 4096, nullptr, 1, nullptr) == pdPASS;
  }
  if (!s_tempWorkerReady) {
    if (s_tempRebindQueue) vQueueDelete(s_tempRebindQueue);
    if (s_tempScanResults) vQueueDelete(s_tempScanResults);
    commsLog("error", "Temperature worker unavailable");
  }

  i2cdev_init();

  if (!ads1115Init()) {
    commsLog("error", "ADS1115 (Voltmeter) initialization failed");
  }

  rtcReady = ds3231Init();
  if (rtcReady) {
    s_rtcColdBootDetected = true;
    syncSystemTimeFromRtc();
    if (FEAT_RTC_TEMP_TELEMETRY) {
      rtcTempC = ds3231ReadTemp();
    }
    ds3231_enable_squarewave(&rtc_dev);
    ds3231_set_squarewave_freq(&rtc_dev, DS3231_SQWAVE_1HZ);

    // Route GPIO 36 back to digital GPIO matrix and enable input buffer
    rtc_gpio_deinit((gpio_num_t)RTC_SQW_PIN);
    RTCIO.sensor_pads.sense1_mux_sel = 0;
    RTCIO.sensor_pads.sense1_fun_sel = 0;
    RTCIO.sensor_pads.sense1_fun_ie = 1;
    RTCIO.sensor_pads.sense1_hold = 0;

    gpio_config_t sqw_conf = {};
    sqw_conf.intr_type = GPIO_INTR_NEGEDGE;
    sqw_conf.mode = GPIO_MODE_INPUT;
    sqw_conf.pin_bit_mask = (1ULL << RTC_SQW_PIN);
    sqw_conf.pull_down_en = GPIO_PULLDOWN_DISABLE;
    sqw_conf.pull_up_en = GPIO_PULLUP_DISABLE;
    gpio_config(&sqw_conf);

    gpio_install_isr_service(0);
    gpio_isr_handler_add((gpio_num_t)RTC_SQW_PIN, onRtcSqwIsr, NULL);
    commsLog("info", "DS3231 (RTC) detected at cold boot. Hardware SQW 1Hz pacing active.");
  } else {
    s_rtcColdBootDetected = false;
    commsLog("info", "DS3231 (RTC) not detected - using system clock fallback");
    rtcTempC = NAN;
    rtcHwSqwOccurred = false;

    // Ensure floating GPIO 36 does not generate interrupts when RTC module is missing
    gpio_config_t sqw_conf = {};
    sqw_conf.intr_type = GPIO_INTR_DISABLE;
    sqw_conf.mode = GPIO_MODE_INPUT;
    sqw_conf.pin_bit_mask = (1ULL << RTC_SQW_PIN);
    sqw_conf.pull_down_en = GPIO_PULLDOWN_DISABLE;
    sqw_conf.pull_up_en = GPIO_PULLUP_DISABLE;
    gpio_config(&sqw_conf);
  }

  analyzerInit();
  analyzerStartCore0();
  analyzerSetEnabled(true);

  rtcHwSqwOccurred = false;
  s_sqwTickCounter = 0;
  s_lastSqwTickMs = sensorMillis();
}

static bool temperatureValid(float value, float prevValue) {
  if (std::isnan(value) || value <= -55.0f || value >= 125.0f) return false;
  // Reject DS18B20 85.0C power-on reset sentinel unless previous reading was near 80..90C
  if (std::fabs(value - 85.0f) < 0.05f && (std::isnan(prevValue) || prevValue < 80.0f || prevValue > 90.0f)) {
    return false;
  }
  return true;
}

static float temperatureForRole(TempSensorRole role) {
  const auto reading = readTemperature(role);
  if (sensorMillis() - reading.sampledAtMs >= TEMP_SAMPLE_TTL_MS) return NAN;
  return reading.celsius;
}

bool sensorsRequestTempScan() {
  if (!s_tempWorkerReady) return false;
  s_tempScanPending.store(1);
  return true;
}

bool sensorsTakeTempScan(TempSensorScanResult& result) {
  return s_tempWorkerReady && xQueueReceive(s_tempScanResults, &result, 0) == pdPASS;
}

static void temperatureTick(uint32_t now) {
  if (!ds18b20_bus) return;

  if (s_tempConverting) {
    if (now - s_tempStartedAtMs < TEMP_CONVERSION_MS) return;
    s_tempConverting = false;
    s_tempReadRole = 0;
  }

  if (s_tempReadRole < TEMP_ROLE_COUNT) {
    const uint8_t role = s_tempReadRole++;
    const auto& slot = s_tempSlots[role];
    float sample = NAN;
    const float prevSample = readTemperature(role).celsius;
    if (slot.handle && ds18b20_get_temperature(slot.handle, &sample) == ESP_OK &&
        temperatureValid(sample, prevSample)) {
      s_tempFailCount[role] = 0;
      publishTemperature(role, sample, sensorMillis());
    } else if (!slot.handle || ++s_tempFailCount[role] >= TEMP_MAX_CONSECUTIVE_FAILS) {
      publishTemperature(role, NAN, 0);
    }
    return;
  }

  if (now - s_tempStartedAtMs < TEMP_PERIOD_MS) return;
  s_tempStartedAtMs = now;
  uint8_t command[] = {ONEWIRE_CMD_SKIP_ROM, DS18B20_CONVERT_TEMP};
  if (onewire_bus_reset(ds18b20_bus) == ESP_OK &&
      onewire_bus_write_bytes(ds18b20_bus, command, sizeof(command)) == ESP_OK) {
    s_tempStartedAtMs = sensorMillis();
    s_tempConverting = true;
  } else {
    for (int role = 0; role < TEMP_ROLE_COUNT; ++role) {
      if (!s_tempSlots[role].handle || ++s_tempFailCount[role] >= TEMP_MAX_CONSECUTIVE_FAILS) {
        publishTemperature(role, NAN, 0);
      }
    }
  }
}

static void temperatureWorker(void*) {
  for (;;) {
    TempAssignments assignments;
    if (xQueueReceive(s_tempRebindQueue, &assignments, 0) == pdPASS) {
      sensorsBindDevices(assignments);
    }
    // The bus driver can wait on RMT; keep it out of the control task.
    if (!s_tempConverting && s_tempReadRole == TEMP_ROLE_COUNT && s_tempScanPending.exchange(0) != 0) {
      TempSensorScanResult result{};
      result.count = sensorsScan1WireBus(result.devices, sizeof(result.devices) / sizeof(result.devices[0]));
      xQueueOverwrite(s_tempScanResults, &result);
    }
    temperatureTick(sensorMillis());
    vTaskDelay(pdMS_TO_TICKS(5));
  }
}

void sensorsTick(uint32_t now) {
  ads1115Tick(now);
  i2cScanTick(now);

  // 1 Hz SQW pulse handling (Hardware DS3231 SQW or software fallback)
  // Evaluated on every tick for zero jitter and perfectly paced 1 Hz pulses
  bool hwPulse = false;
  if (rtcHwSqwOccurred) {
    rtcHwSqwOccurred = false;
    hwPulse = true;
  }

  bool hwValid = sensorsIsSqwHwValid();

  if (rtcReady && hwPulse) {
    s_sqwTickCounter++;
    s_lastSqwTickMs = now;

    // Update system time strictly paced by 1 Hz SQW hardware pulse
    if (s_sqwEpoch > 0) {
      s_sqwEpoch++;
      struct timeval tv = { .tv_sec = s_sqwEpoch, .tv_usec = 0 };
      settimeofday(&tv, NULL);
    } else {
      syncSystemTimeFromRtc();
    }
  } else {
    // Fallback: ONLY if physical SQW is not connected (!hwValid) or missing pulses (>= 1800 ms)
    uint32_t fallbackTimeoutMs = hwValid ? 1800 : 1000;
    if (now - s_lastSqwTickMs >= fallbackTimeoutMs) {
      s_sqwTickCounter++;
      s_lastSqwTickMs = now;
      if (s_sqwEpoch > 0) {
        s_sqwEpoch++;
        struct timeval tv = { .tv_sec = s_sqwEpoch, .tv_usec = 0 };
        settimeofday(&tv, NULL);
      } else {
        syncSystemTimeFromRtc();
      }
    }
  }

  // Periodic non-blocking background RTC temp read (every 30s)
  static uint32_t lastRtcTempMs = 0;
  if (now - lastRtcTempMs >= 30000 || lastRtcTempMs == 0) {
    lastRtcTempMs = now;
    if (rtcReady && FEAT_RTC_TEMP_TELEMETRY) {
      rtcTempC = ds3231ReadTemp();
    } else {
      rtcTempC = NAN;
    }
  }

  // Periodic background RTC time resync to guarantee zero drift (every 30m if SQW valid, or 60s if fallback)
  static uint32_t lastRtcSyncMs = 0;
  uint32_t resyncIntervalMs = hwValid ? 1800000 : 60000;
  if (rtcReady && (now - lastRtcSyncMs >= resyncIntervalMs)) {
    lastRtcSyncMs = now;
    uint8_t sec = 0, min = 0, hour = 0, day = 0, month = 0;
    uint16_t year = 0;
    if (ds3231GetTime(sec, min, hour, day, month, year)) {
      struct tm tm_val = {};
      tm_val.tm_sec = sec;
      tm_val.tm_min = min;
      tm_val.tm_hour = hour;
      tm_val.tm_mday = day;
      tm_val.tm_mon = month - 1;
      tm_val.tm_year = year >= 1900 ? year - 1900 : year;
      time_t dsEpoch = mktime(&tm_val);
      if (dsEpoch > 0) {
        // Only update s_sqwEpoch if difference >= 2 seconds to prevent mid-second colon flicker
        int64_t diff = (int64_t)dsEpoch - (int64_t)s_sqwEpoch;
        if (s_sqwEpoch == 0 || diff < -1 || diff > 1) {
          s_sqwEpoch = dsEpoch;
          struct timeval tv = { .tv_sec = dsEpoch, .tv_usec = 0 };
          settimeofday(&tv, NULL);
        }
      }
    }
  }
}

VoltageSample sensorsGetVoltage(uint8_t channel) {
  if (channel >= sizeof(s_voltages) / sizeof(s_voltages[0])) {
    return {NAN, 0, VoltageSampleStatus::I2cError};
  }
  VoltageSample sample = s_voltages[channel];
  if (sample.status == VoltageSampleStatus::Valid &&
      sensorMillis() - sample.sampledAtMs >= VOLTAGE_SAMPLE_TTL_MS) {
    sample.volts = NAN;
    sample.status = VoltageSampleStatus::Stale;
  }
  return sample;
}

float getVoltageInstant() { return sensorsGetVoltage(ADS_CHANNEL_SMPS).volts; }
float getVoltageStandby() { return sensorsGetVoltage(ADS_CHANNEL_STBY).volts; }
float getVoltageVdd() { return sensorsGetVoltage(ADS_CHANNEL_VDD).volts; }
float getVoltageEsp32() { return sensorsGetVoltage(ADS_CHANNEL_ESP32).volts; }

float getHeatsinkC() {
  float hottest = NAN;
  for (int role = 0; role < TEMP_ROLE_COUNT; ++role) {
    const float sample = temperatureForRole(static_cast<TempSensorRole>(role));
    if (!std::isnan(sample) && (std::isnan(hottest) || sample > hottest)) hottest = sample;
  }
  return hottest;
}

bool sensorsTemperatureFault() {
  for (int role = 0; role < TEMP_ROLE_COUNT; ++role) {
    if ((role == TEMP_ROLE_CLASS_AB || stateGetTempRom(role) != 0) &&
        std::isnan(temperatureForRole(static_cast<TempSensorRole>(role)))) return true;
  }
  return false;
}

bool sensorsRecheckRtc() {
  bool prevReady = rtcReady;
  rtcReady = ds3231Init();
  if (rtcReady) {
    syncSystemTimeFromRtc();
    if (FEAT_RTC_TEMP_TELEMETRY) {
      rtcTempC = ds3231ReadTemp();
    }
    if (!prevReady) {
      ds3231_enable_squarewave(&rtc_dev);
      ds3231_set_squarewave_freq(&rtc_dev, DS3231_SQWAVE_1HZ);
      rtc_gpio_deinit((gpio_num_t)RTC_SQW_PIN);
      RTCIO.sensor_pads.sense1_mux_sel = 0;
      RTCIO.sensor_pads.sense1_fun_sel = 0;
      RTCIO.sensor_pads.sense1_fun_ie = 1;
      RTCIO.sensor_pads.sense1_hold = 0;
      gpio_set_intr_type((gpio_num_t)RTC_SQW_PIN, GPIO_INTR_NEGEDGE);
      gpio_isr_handler_add((gpio_num_t)RTC_SQW_PIN, onRtcSqwIsr, NULL);
    }
  } else {
    rtcTempC = NAN;
    rtcHwSqwOccurred = false;
    if (prevReady) {
      gpio_isr_handler_remove((gpio_num_t)RTC_SQW_PIN);
      gpio_set_intr_type((gpio_num_t)RTC_SQW_PIN, GPIO_INTR_DISABLE);
    }
  }
  return rtcReady;
}

float sensorsGetRtcTempC() {
  if (!FEAT_RTC_TEMP_TELEMETRY) return NAN;
  return rtcTempC;
}

// 100% non-blocking runtime getters reading ESP-IDF synchronized wall-clock time
bool sensorsGetTimeISO(char* out, size_t n) {
  if (!out || n == 0) return false;
  time_t now_sec = (s_sqwEpoch > 0) ? s_sqwEpoch : 0;
  if (now_sec == 0) {
    time(&now_sec);
  }
  struct tm t;
  gmtime_r(&now_sec, &t);
  snprintf(out, n, "%04d-%02d-%02dT%02d:%02d:%02d",
           t.tm_year + 1900, t.tm_mon + 1, t.tm_mday,
           t.tm_hour, t.tm_min, t.tm_sec);
  return true;
}

uint32_t sensorsSqwGetTickCount() {
  return s_sqwTickCounter;
}

bool sensorsSqwConsumeTick() {
  static uint32_t s_consumedTickCount = 0;
  if (s_consumedTickCount != s_sqwTickCounter) {
    s_consumedTickCount = s_sqwTickCounter;
    return true;
  }
  return false;
}

bool sensorsGetColonState() {
  if (s_sqwEpoch > 0) {
    // Standard digital clock colon: strictly locked to 1 Hz epoch pacing
    return (s_sqwEpoch % 2 == 0);
  }
  // Fallback before RTC sync: strictly alternate on each 1 Hz tick
  return (s_sqwTickCounter % 2 == 0);
}

void analyzerGetBytes(uint8_t outBands[], size_t nBands) {
  if (!outBands || nBands == 0) return;
  StatusGuard guard(analyzerMutex);
  const uint8_t *bands = analyzerGetBands();
  uint8_t len = analyzerGetBandsLen();
  size_t copy = nBands < static_cast<size_t>(len) ? nBands : static_cast<size_t>(len);

  if (bands) {
    std::memcpy(outBands, bands, copy);
  }

  if (nBands > copy) {
    std::memset(outBands + copy, 0, nBands - copy);
  }
}

void sensorsSetAnalyzerEnabled(bool en) {
  analyzerSetEnabled(en);
}

bool sensorsGetRtcTime(uint8_t& hours, uint8_t& minutes) {
  time_t now_sec = (s_sqwEpoch > 0) ? s_sqwEpoch : 0;
  if (now_sec == 0) {
    time(&now_sec);
  }
  struct tm t;
  gmtime_r(&now_sec, &t);
  hours = (uint8_t)t.tm_hour;
  minutes = (uint8_t)t.tm_min;
  return true;
}

bool sensorsGetUnixTime(uint32_t& epochOut) {
  if (s_sqwEpoch > 0) {
    epochOut = (uint32_t)s_sqwEpoch;
  } else {
    time_t now_sec = 0;
    time(&now_sec);
    epochOut = (uint32_t)now_sec;
  }
  return true;
}

bool sensorsSetUnixTime(uint32_t epoch) {
  // Always update ESP-IDF system clock and SQW epoch tracker
  s_sqwEpoch = (time_t)epoch;
  struct timeval tv = { .tv_sec = (time_t)epoch, .tv_usec = 0 };
  settimeofday(&tv, NULL);

  if (!rtcReady) return true; // System clock successfully synced

  uint32_t sec = epoch % 60; epoch /= 60;
  uint32_t min = epoch % 60; epoch /= 60;
  uint32_t hour = epoch % 24; epoch /= 24;

  uint32_t year = 1970;
  while (true) {
    uint32_t daysInYear = (year % 4 == 0) ? 366 : 365;
    if (epoch < daysInYear) break;
    epoch -= daysInYear;
    year++;
  }
  static const uint8_t monthDays[] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
  uint8_t month = 1;
  for (int i = 0; i < 12; i++) {
    uint8_t mDays = monthDays[i];
    if (i == 1 && (year % 4 == 0)) mDays = 29;
    if (epoch < mDays) break;
    epoch -= mDays;
    month++;
  }
  uint8_t day = (uint8_t)epoch + 1;
  return ds3231SetTime(sec, min, hour, day, month, year);
}

bool sensorsIsRtcReady() {
  return rtcReady;
}

bool sensorsIsRtcColdBootDetected() {
  return s_rtcColdBootDetected;
}

bool sensorsHasDs18b20() {
  return readTemperature(TEMP_ROLE_CLASS_AB).bound || readTemperature(TEMP_ROLE_CLASS_D).bound ||
         readTemperature(TEMP_ROLE_SMPS).bound;
}

float sensorsGetTempClassAB() {
  return temperatureForRole(TEMP_ROLE_CLASS_AB);
}

float sensorsGetTempClassD() {
  return temperatureForRole(TEMP_ROLE_CLASS_D);
}

float sensorsGetTempSmps() {
  return temperatureForRole(TEMP_ROLE_SMPS);
}

uint64_t sensorsGetRomClassAB() {
  return stateGetTempRom(TEMP_ROLE_CLASS_AB);
}

uint64_t sensorsGetRomClassD() {
  return stateGetTempRom(TEMP_ROLE_CLASS_D);
}

uint64_t sensorsGetRomSmps() {
  return stateGetTempRom(TEMP_ROLE_SMPS);
}

bool sensorsIsTempOnline(TempSensorRole role) {
  if ((int)role < 0 || (int)role >= TEMP_ROLE_COUNT) return false;
  return !std::isnan(temperatureForRole(role));
}

bool sensorsIsSqwHwValid() {
  if (!rtcReady) return false;
  uint32_t now_us = (uint32_t)esp_timer_get_time();
  // Pulsa fisik harus pernah diterima dalam 2.5 detik terakhir
  if (s_hwSqwLastUs == 0 || (now_us - s_hwSqwLastUs) > 2500000ULL) {
    return false;
  }
  // Periode berada di rentang frekuensi 1 Hz yang wajar (750 ms .. 1250 ms) dengan toleransi latency
  return (s_hwSqwPeriodUs >= 750000 && s_hwSqwPeriodUs <= 1250000) ||
         (s_hwSqwPeriodUs == 0 && s_hwSqwPulseCount > 0);
}

float sensorsGetSqwFrequency() {
  if (!sensorsIsSqwHwValid()) return 0.0f;
  if (s_hwSqwPeriodUs == 0) return 0.0f;
  return 1000000.0f / (float)s_hwSqwPeriodUs;
}

const char* sensorsGetSqwStatusStr() {
  uint32_t now_us = (uint32_t)esp_timer_get_time();
  if (s_hwSqwLastUs == 0 || (now_us - s_hwSqwLastUs) > 2500000ULL) {
    return "DISCONNECTED";
  }
  if (s_hwSqwPeriodUs < 750000 || s_hwSqwPeriodUs > 1250000) {
    return "INVALID_FREQ";
  }
  return "VALID_1HZ";
}
