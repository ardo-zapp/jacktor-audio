#include "power.h"
#include "power_hw.h"
#include "power_fault.h"
#include "config.h"
#include "state.h"
#include "sensors.h"
#include "comms.h"
#include "analyzer.h"
#include "tm1637.h"
#include "buzzer.h"
#include "gaia.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include <cmath>
#include <cstring>

static bool relayOn = false;
static bool relayRequested = false;
static PowerStateListener powerListener = nullptr;

static bool audioRelayOn = false;
static bool spkPwr = false;
static bool spkHwOn = false;

static bool btEn = false;
static bool btHwOn = false;
static bool btMode = false;
static uint32_t btLossSinceMs = 0;
static uint32_t btLowSinceMs = 0;
static uint32_t btLastAuxMs = 0;
static bool btInitializing = false;
static uint32_t btPowerOnMs = 0;
static bool btFailedPerm = false;
static bool btHardCycling = false;
static uint32_t btHardCycleStartMs = 0;

static uint32_t smpsSoftstartUntilMs = 0;
static uint32_t smpsValidSince = 0;
static SmpsFaultState smpsFault;
static bool smpsQualified = false;
static bool smpsUvTiming = false;
static uint32_t smpsUvSinceMs = 0;

static bool protectFaultLatched = false;
static bool protectFaultLogged = false;
static bool alarmsSilenced = false;

static bool qccProtectOk = true;
static bool qccProtectFaultLatched = false;
static bool qccProtectActiveLogged = false;
static uint32_t qccProtectArmUntilMs = 0;
static uint32_t qccProtectLastChangeMs = 0;

static bool runtimeBypassActive = false;
static bool otpLatched = false;
static bool safeModeActive = SAFE_MODE_SOFT;
static uint32_t sleepTargetEpoch = 0;
static bool fanBootTestDone = false;
static uint32_t fanBootTestUntilMs = 0;
static bool s_debouncedBt = false;
static uint32_t s_btDebounceMs = 0;
static bool s_lastBtRaw = false;
static uint32_t s_btHighSinceMs = 0;
static uint32_t s_btLowSinceMs = 0;
static uint32_t s_lastHighDurationMs = 0;
static uint32_t s_lastLowDurationMs = 0;

static void btDetectionReset(uint32_t now) {
  s_debouncedBt = powerHwReadBtStatus();
  s_lastBtRaw = s_debouncedBt;
  s_btDebounceMs = now;
  s_btHighSinceMs = s_debouncedBt ? now : 0;
  s_btLowSinceMs = s_debouncedBt ? 0 : now;
  s_lastHighDurationMs = 0;
  s_lastLowDurationMs = 0;
  powerHwResetBtLastLowMs();
  btMode = false;
}

static inline uint32_t millis() {
  return (uint32_t)(esp_timer_get_time() / 1000ULL);
}

static inline void delay(uint32_t ms) {
  vTaskDelay(pdMS_TO_TICKS(ms));
}

static void notifyPowerChange(bool prevOn, bool nowOn, PowerChangeReason reason) {
  if (powerListener && prevOn != nowOn) {
    powerListener(prevOn ? PowerState::On : PowerState::Standby,
                  nowOn ? PowerState::On : PowerState::Standby, reason);
  }
}

static void applyRelay(bool on) {
  powerHwSetRelaySmps(on);
  powerHwSetRelayAudio(audioRelayOn);

  if (on != relayOn) {
    relayOn = on;
  }
}

static void applySpeakerPower() {
  if (powerIsInitializing()) return; // Step 5 owns the speaker output during self-test.
  const bool shouldHwOn = relayOn && spkPwr && smpsQualified && !smpsFault.active &&
                          !protectFaultLatched && !safeModeActive && !otpLatched;
  powerHwSetSpeakerPins(shouldHwOn);
  spkHwOn = powerHwSpeakerOn();
}

void powerQualifySmps() {
  smpsQualified = true;
  smpsFault = {};
  smpsUvTiming = false;
}

SmpsFaultState powerGetSmpsFault() { return smpsFault; }

void powerTripSmps(SmpsFaultCause cause) {
  const bool startup = powerIsInitializing();
  smpsFault = {cause, true, true, startup ? SmpsFaultPhase::Startup : SmpsFaultPhase::Runtime};

  powerHwSetSpeakerPins(false);
  powerHwSetRelaySmps(false);
  spkHwOn = false;
  const char* message = smpsFaultError(cause);
  if (startup) {
    const char* code = cause == SmpsFaultCause::Hardware ? "e-02" :
                       cause == SmpsFaultCause::Undervoltage ? "e-09" :
                       cause == SmpsFaultCause::Sensor ? "e-01" : nullptr;
    stateSelfTestAbortSmps(message, code);
  } else {
    powerSetMainRelay(false, PowerChangeReason::SmpsFaultDetect);
    buzzStop();
    buzzPattern(BuzzPatternId::SMPS_ERROR);
  }
  stateSetLastFault(message);
  commsLog("error", message);
}

static bool checkSmpsRuntime(uint32_t now) {
  if (!powerIsOn() || !smpsQualified) return false;
  const auto sample = sensorsGetVoltage(ADS_CHANNEL_SMPS);
  if (!powerHwSmpsOn() || powerHwReadSmpsFault()) {
    powerTripSmps(SmpsFaultCause::Hardware);
  } else if (sample.status != VoltageSampleStatus::Valid) {
    powerTripSmps(SmpsFaultCause::Sensor);
  } else if (sample.volts > stateSmpsOvThresh()) {
    powerTripSmps(SmpsFaultCause::Overvoltage);
  } else if (sample.volts < stateSmpsCutoffV()) {
    powerHwSetSpeakerPins(false);
    spkHwOn = false;
    if (powerIsInitializing()) {
      powerTripSmps(SmpsFaultCause::Undervoltage);
      return true;
    }
    if (!smpsUvTiming) {
      smpsUvSinceMs = now;
      smpsUvTiming = true;
      if (!smpsFault.active) {
        smpsFault = {SmpsFaultCause::Undervoltage, false, true, SmpsFaultPhase::Runtime};
        buzzPattern(BuzzPatternId::WARNING_LOW_VOLT);
        commsForceTelemetry();
      }
    } else if (now - smpsUvSinceMs >= 1000) {
      powerTripSmps(SmpsFaultCause::Undervoltage);
      return true;
    }
    return false;
  } else {
    smpsUvTiming = false;
    if (smpsFault.active && sample.volts >= stateSmpsRecoveryV()) {
      smpsFault = {};
      commsForceTelemetry();
    }
    return false;
  }
  return true;
}

static void applyBtHardware(uint32_t now) {
  if (btHardCycling) {
    return;
  }
  bool shouldHwOn = false;
  bool isSelftestRunning = (stateSelfTestGetStatus() == SelfTestStatus::RUNNING);

  if (isSelftestRunning && btEn) {
    shouldHwOn = stateSelfTestIsBtStepActive();
  } else if (btInitializing && btEn) {
    shouldHwOn = true;
  } else if (relayOn && btEn) {
    if (powerSmpsSoftstartActive()) shouldHwOn = false;
    else if (smpsFault.active) shouldHwOn = false;
    else shouldHwOn = true;
  }

  if (shouldHwOn != btHwOn) {
    powerHwSetBtPins(shouldHwOn);
    btHwOn = shouldHwOn;
    if (shouldHwOn) {
      btPowerOnMs = millis();
      qccProtectArmUntilMs = btPowerOnMs + 2500U;
      qccProtectLastChangeMs = btPowerOnMs;
      qccProtectOk = powerHwReadBtReady();
      qccProtectActiveLogged = false;
    } else {
      btPowerOnMs = 0;
      qccProtectArmUntilMs = 0;
    }
  }
}

static void fanTick(uint32_t now) {
  if (sensorsTemperatureFault()) {
    powerHwSetFanDuty(1023);
    return;
  }

  if (!fanBootTestDone) {
      if (now >= fanBootTestUntilMs) {
          fanBootTestDone = true;
      } else {
          return;
      }
  }

  if (powerIsOn() && stateSelfTestGetStatus() == SelfTestStatus::RUNNING) {
      uint16_t selftestOverride = stateSelfTestGetFanDutyOverride();
      if (selftestOverride <= 1023) {
          powerHwSetFanDuty(selftestOverride);
          return;
      }
  }

  FanMode mode = stateGetFanMode();
  uint16_t duty = 0;
  float tc = getHeatsinkC();

  if (powerIsOn() && !powerIsInitializing()) {
    if (!isnan(tc) && tc >= (stateOtpThresh() - 10.0f)) {
        duty = 1023;
        static uint32_t lastThermalWarnMs = 0;
        if (millis() - lastThermalWarnMs >= 10000) {
            commsLog("warn", "thermal_throttling_high_temp");
            lastThermalWarnMs = millis();
        }
    } else if (mode == FanMode::CUSTOM) {
      duty = stateGetFanCustomDuty();
    } else if (mode == FanMode::FAILSAFE) {
      duty = 1023;
    } else {
      static float integral = 0.0f;
      static float prevError = 0.0f;
      static uint32_t lastPidMs = 0;
      static uint16_t lastDuty = FAN_AUTO_MIN;

      if (lastPidMs == 0) lastPidMs = now;
      if (now - lastPidMs >= 1000) {
          float dt = (now - lastPidMs) / 1000.0f;
          lastPidMs = now;

          float setpoint = statePidSetpoint();
          float error = tc - setpoint;

          integral += error * dt;
          if (integral > 1000.0f) integral = 1000.0f;
          else if (integral < -1000.0f) integral = -1000.0f;

          float derivative = (error - prevError) / dt;
          prevError = error;

          float output = (statePidKp() * error) + (statePidKi() * integral) + (statePidKd() * derivative);

          // In runtime: always maintain quiet baseline rotation (FAN_AUTO_MIN) when cool
          float dutyFloat = FAN_AUTO_MIN + output;

          if (dutyFloat > 1023.0f) {
              lastDuty = 1023;
          } else if (dutyFloat < FAN_AUTO_MIN) {
              lastDuty = FAN_AUTO_MIN;
          } else {
              lastDuty = static_cast<uint16_t>(dutyFloat);
          }
      }
      duty = lastDuty;
    }
  } else {
    // STANDBY / POWER OFF mode:
    // Fan is completely OFF when cool, but spins to cool down heatsink if hot.
    static bool standbyCoolingActive = false;
    if (!isnan(tc)) {
        if (!standbyCoolingActive && tc >= 50.0f) {
            standbyCoolingActive = true;
        } else if (standbyCoolingActive && tc < 42.0f) {
            standbyCoolingActive = false;
        }
    } else {
        standbyCoolingActive = false;
    }

    if (standbyCoolingActive) {
        // Heatsink is hot in standby: spin fan to cool down with smooth curve
        float dutyFloat = FAN_AUTO_MIN + (tc - 42.0f) * 35.0f;
        if (dutyFloat > 1023.0f) dutyFloat = 1023.0f;
        else if (dutyFloat < FAN_AUTO_MIN) dutyFloat = FAN_AUTO_MIN;
        duty = static_cast<uint16_t>(dutyFloat);
    } else {
        // Cooled down or cold boot in standby: Fan OFF (duty 0)
        duty = 0;
    }
  }

  powerHwSetFanDuty(duty);
}

void powerSetRuntimeBypass(bool active) {
  runtimeBypassActive = active;
  if (active) {
    commsLog("warn", "temporary_runtime_bypass_activated");
  }
}

bool powerIsRuntimeBypassActive(void) {
  return runtimeBypassActive;
}

bool powerIsInitializing() {
  return (stateSelfTestGetStatus() == SelfTestStatus::RUNNING);
}

uint32_t powerGetBtPowerOnMs() {
  return btPowerOnMs;
}

bool powerBtHardCycling() {
  return btHardCycling;
}

bool powerBtFailedPerm() {
  return btFailedPerm;
}

void powerClearBtFailedPerm() {
  btFailedPerm = false;
}

void powerSetBtFailedPerm(bool failed) {
  btFailedPerm = failed;
}

void powerBypassBtInitializing() {
  btInitializing = false;
  btFailedPerm = false;
}

void powerNotifyBtConnected() {
  btInitializing = false;
}

void powerPrepareSelfTest() {
  powerHwSetSpeakerPins(false);
  powerHwSetRelayAudio(false);
  powerHwSetRelaySmps(false);
  smpsQualified = false;
  smpsUvTiming = false;
  if (!smpsFault.latched) smpsFault = {};
  relayOn = false;
  audioRelayOn = false;
  spkHwOn = false;
}

void powerCompleteSelfTest() {
  relayOn = true;
  relayRequested = true;
  audioRelayOn = true;
  spkPwr = stateSpeakerPowerOn();
  btEn = stateBtEnabled();

  smpsSoftstartUntilMs = 0;
  smpsValidSince = millis();
  qccProtectArmUntilMs = millis() + 2500U;
  qccProtectLastChangeMs = millis();
  qccProtectOk = powerHwReadBtReady();

  btDetectionReset(millis());

  applyRelay(true);
  applyBtHardware(millis());
  applySpeakerPower();
}

void powerApplyBtHardware() {
  applyBtHardware(millis());
}

void powerHardCycleBt() {
  powerHwSetBtPins(false);
  btHwOn = false;
  btHardCycleStartMs = millis();
  btHardCycling = true;
  btPowerOnMs = 0;
  qccProtectArmUntilMs = 0;
  commsLog("info", "Starting QCC non-blocking hard power cycle (BT pins pulled low)...");
}

void powerInit() {
  powerHwInit();

  relayRequested = false;
  relayOn = false;
  audioRelayOn = false;
  powerHwSetRelaySmps(false);
  powerHwSetRelayAudio(false);

  spkPwr = stateSpeakerPowerOn();
  spkHwOn = false;
  powerHwSetSpeakerPins(false);

  btEn = stateBtEnabled();
  btHwOn = false;
  powerHwSetBtPins(false);

  uint32_t now = millis();
  btLastAuxMs = now;
  btLowSinceMs = 0;
  btDetectionReset(now);
  protectFaultLatched = false;
  protectFaultLogged = false;
  qccProtectOk = powerHwReadBtReady();
  qccProtectLastChangeMs = now;
  qccProtectFaultLatched = false;
  qccProtectActiveLogged = false;
  qccProtectArmUntilMs = 0;
  btInitializing = false;
  btPowerOnMs = 0;

  if (FEAT_FAN_BOOT_TEST) {
    fanBootTestDone = false;
    fanBootTestUntilMs = now + FAN_BOOT_TEST_MS;
    powerHwSetFanDuty(FAN_BOOT_TEST_DUTY);
  } else {
    fanBootTestDone = true;
    powerHwSetFanDuty(0);
  }

  applyBtHardware(now);
  if (safeModeActive) {
    powerHwSetFanDuty(0);
    powerHwSetSpeakerPins(false);
    spkPwr = false;
    commsLog("warn", "safe_mode");
  }
}

void powerTick(const uint32_t now) {
  float currentTemp = getHeatsinkC();

  if (checkSmpsRuntime(now)) return;

  spkHwOn = powerHwSpeakerOn();
#if FEAT_SPK_PROTECT_ENABLE
  if (spkHwOn && !protectFaultLatched &&
      !(powerIsInitializing() && stateSelfTestGetCurrentStep() == 5) &&
      now - powerHwSpeakerOnSince() >= SPK_PROTECT_ARM_MS) {
    if (!powerHwReadSpkProtect()) {
      powerHwSetSpeakerPins(false);
      spkHwOn = false;
      protectFaultLatched = true;
      stateSetLastFault("speaker_protector_trip");
      commsLog("error", "speaker_protector_fault_gpio35_low");
      commsForceTelemetry();
    } else if (!protectFaultLogged) {
      protectFaultLogged = true;
      commsLog("info", "speaker_protector_active_gpio35_ok");
    }
  }
#endif

  if (powerIsOn() && !std::isnan(currentTemp) && currentTemp >= stateOtpThresh() && !otpLatched) {
    otpLatched = true;
    powerSetMainRelay(false, PowerChangeReason::Command);
    powerHwSetFanDuty(1023);
    stateSetLastFault("over_temperature");
    commsLog("error", "over_temperature");
    return;
  }

  if (btHardCycling) {
      if (now - btHardCycleStartMs >= 1000) {
          powerHwSetBtPins(true);
          btHwOn = true;
          btPowerOnMs = now;
          btHardCycling = false;
          qccProtectArmUntilMs = now + 2500U;
          qccProtectLastChangeMs = now;
          qccProtectOk = powerHwReadBtReady();
          qccProtectActiveLogged = false;
          commsLog("info", "QCC non-blocking hard power cycle complete (BT pins pulled high).");
      }
  }

  static float lastTemp = 0.0f;
  static uint32_t lastTempCheckMs = 0;
  if (!isnan(currentTemp) && powerIsOn() && spkHwOn) {
      if (lastTempCheckMs == 0) {
          lastTemp = currentTemp;
          lastTempCheckMs = now;
      } else if (now - lastTempCheckMs >= 1000) {
          float riseRate = currentTemp - lastTemp;
          if (riseRate >= 2.0f) {
              powerHwSetSpeakerPins(false);
              spkHwOn = false;
              commsLog("error", "emergency_mute_abnormal_temp_rise");
              buzzPattern(BuzzPatternId::PROTECT_LONG);
          }
          lastTemp = currentTemp;
          lastTempCheckMs = now;
      }
  } else {
      lastTempCheckMs = 0;
  }

  if (powerIsOn() && spkHwOn && analyzerIsClipping()) {
      static uint32_t lastClipLogMs = 0;
      if (now - lastClipLogMs >= 5000) {
          lastClipLogMs = now;
          commsLog("warn", "audio_signal_clipping_detected");
      }
  }

  if (!isnan(currentTemp) && currentTemp > stateGetPeakTemp()) {
      stateSetPeakTemp(currentTemp);
  }

  static uint32_t lastMaintCheckMins = 0;
  uint32_t currentTotalMins = stateGetTotalMinutes();
  if (lastMaintCheckMins == 0) lastMaintCheckMins = currentTotalMins;
  if (currentTotalMins >= lastMaintCheckMins + 60000) {
      commsLog("info", "maintenance_due_check_heatsink_dust");
      lastMaintCheckMins = currentTotalMins;
  }

  static uint32_t lastMinuteUpdateMs = 0;
  static uint32_t lastHourlyNvsSaveMs = 0;
  if (powerIsOn()) {
      if (lastMinuteUpdateMs == 0) {
          lastMinuteUpdateMs = now;
          lastHourlyNvsSaveMs = now;
      }

      if (now - lastMinuteUpdateMs >= 60000) {
          stateSetTotalMinutes(stateGetTotalMinutes() + 1);
          lastMinuteUpdateMs = now;
      }

      if (now - lastHourlyNvsSaveMs >= 3600000) {
          stateSaveRuntimeStats();
          lastHourlyNvsSaveMs = now;
          commsLog("info", "hourly_stats_backup_saved");
      }
  } else {
      lastMinuteUpdateMs = 0;
      lastHourlyNvsSaveMs = 0;

      // Standby fail-safe: actively enforce all relays and outputs are strictly OFF in standby
      if (relayOn || relayRequested) {
          relayOn = false;
          relayRequested = false;
          powerHwSetRelaySmps(false);
          gpio_set_level((gpio_num_t)RELAY_SMPS_PIN, RELAY_SMPS_ACTIVE_HIGH ? 0 : 1);
      }
      if (audioRelayOn) {
          audioRelayOn = false;
          powerHwSetRelayAudio(false);
      }
      if (spkHwOn) {
          spkHwOn = false;
          powerHwSetSpeakerPins(false);
          gpio_set_level((gpio_num_t)SPEAKER_POWER_SWITCH_PIN, 0);
      }
      if (btHwOn) {
          btHwOn = false;
          powerHwSetBtPins(false);
          gpio_set_level((gpio_num_t)BT_ENABLE_PIN, 0);
      }
  }

  if (sleepTargetEpoch > 0 && powerIsOn()) {
      uint32_t currentEpoch = 0;
      if (sensorsGetUnixTime(currentEpoch) && currentEpoch >= sleepTargetEpoch) {
          sleepTargetEpoch = 0;
          powerSetMainRelay(false, PowerChangeReason::Command);
      }
  }

  const auto standby = sensorsGetVoltage(ADS_CHANNEL_STBY);
  if (powerIsOn() && standby.status == VoltageSampleStatus::Valid &&
      standby.volts > stateStbyOvThresh()) {
    powerSetMainRelay(false, PowerChangeReason::Command);
    stateSetLastFault("ov_stby");
    commsLog("error", "standby_overvoltage");
    buzzStop();
    buzzPattern(BuzzPatternId::SMPS_ERROR);
    return;
  }

  static uint32_t lastAudioAboveThreshMs = now;
  if (powerIsOn() && stateAutoSenseEnabled()) {
      uint8_t currentVu = analyzerGetVu();
      if (currentVu >= stateAutoSenseThresh()) {
          lastAudioAboveThreshMs = now;
      } else {
          uint32_t timeoutMs = stateAutoSenseTimeout() * 60000UL;
          if (now - lastAudioAboveThreshMs >= timeoutMs) {
              powerSetMainRelay(false, PowerChangeReason::Command);
              lastAudioAboveThreshMs = now;
          }
      }
  } else {
      lastAudioAboveThreshMs = now;
  }

  fanTick(now);

  if (!protectFaultLatched && !qccProtectFaultLatched && !smpsFault.latched && !sensorsTemperatureFault()) {
    alarmsSilenced = false;
  }

  // Runtime QCC Power Detect Monitoring (GPIO 5 / QCC_PWR_DETECT_PIN)
  const bool qccIsHwOn = relayOn && btEn && btHwOn && !btHardCycling && !powerIsInitializing();
  if (qccIsHwOn) {
    bool qccReady = powerHwReadBtReady();
    if (!qccProtectActiveLogged && qccReady) {
      qccProtectActiveLogged = true;
      commsLog("info", "qcc_power_detect_active_gpio5_high");
    }
    const bool qccMonitorAllowed = (qccProtectArmUntilMs > 0) && (now >= qccProtectArmUntilMs);
    if (qccMonitorAllowed) {
      if (qccReady != qccProtectOk) {
        qccProtectOk = qccReady;
        qccProtectLastChangeMs = now;
      } else {
        if (!qccProtectOk && !qccProtectFaultLatched) {
          if (now - qccProtectLastChangeMs >= 1000U) {
            qccProtectFaultLatched = true;
            stateSetLastFault("qcc_power_detect_trip");
            commsLog("error", "qcc_power_detect_fault_gpio5_low");
            if (!alarmsSilenced) {
              buzzStop();
              buzzPattern(BuzzPatternId::PROTECT_LONG);
            }
          }
        }
        if (qccProtectOk && qccProtectFaultLatched) {
          qccProtectFaultLatched = false;
          commsLog("info", "qcc_power_detect_recovered_ok");
          buzzStop();
          btFailedPerm = false;
          gaiaResetConnectionState();
        }
      }
    } else {
      qccProtectOk = qccReady;
      qccProtectLastChangeMs = now;
    }
  } else {
    qccProtectOk = true;
  }

  if (stateSelfTestGetStatus() == SelfTestStatus::RUNNING) {
    btDetectionReset(now);
  } else if (FEAT_BT_AUTOSWITCH_AUX && btHwOn) {
    const bool rawCurrent = powerHwReadBtStatus();

    // 1. Noise Debounce: require raw level to remain steady for >= 30ms
    if (rawCurrent != s_lastBtRaw) {
      s_lastBtRaw = rawCurrent;
      s_btDebounceMs = now;
    }
    if ((now - s_btDebounceMs >= 30) && (s_lastBtRaw != s_debouncedBt)) {
      bool prevDebounced = s_debouncedBt;
      s_debouncedBt = s_lastBtRaw;

      // Track edge transitions and duration of previous state
      if (s_debouncedBt && !prevDebounced) {
        // Rising edge: was LOW, now HIGH
        s_lastLowDurationMs = (s_btLowSinceMs > 0) ? (now - s_btLowSinceMs) : 0;
        s_btLowSinceMs = 0;
        s_btHighSinceMs = now;
      } else if (!s_debouncedBt && prevDebounced) {
        // Falling edge: was HIGH, now LOW
        s_lastHighDurationMs = (s_btHighSinceMs > 0) ? (now - s_btHighSinceMs) : 0;
        s_btHighSinceMs = 0;
        s_btLowSinceMs = now;

        // In BT mode: If it just dropped LOW after a blinking-period pulse (200ms - 2000ms),
        // and previous low duration was also a blinking pulse (200ms - 2000ms), this confirms active BLINKING!
        if (btMode) {
          if (s_lastHighDurationMs >= 200 && s_lastHighDurationMs <= 2000 &&
              s_lastLowDurationMs >= 200 && s_lastLowDurationMs <= 2000) {
            btMode = false;
            commsLog("info", "input_mode_changed_to_aux");
          }
        }
      }
    }

    // 2. Track continuous high and low durations
    if (s_debouncedBt) {
      if (s_btHighSinceMs == 0) s_btHighSinceMs = now;
      s_btLowSinceMs = 0;
    } else {
      if (s_btLowSinceMs == 0) s_btLowSinceMs = now;
      s_btHighSinceMs = 0;
    }

    if (!btMode) {
      // In AUX mode: pin blinks ~1s HIGH / ~1s LOW.
      // Transition to BT only if pin is continuously solid HIGH for >= 3000ms.
      if (s_debouncedBt && (s_btHighSinceMs > 0) && (now - s_btHighSinceMs >= 3000)) {
        btMode = true;
        commsLog("info", "input_mode_changed_to_bt");
      }
    } else {
      // In BT mode: pin is solid HIGH with occasional single heartbeat dip (~800-1000ms).
      // Transition to AUX if pin is continuously LOW for >= 2500ms (disconnected or module powered down).
      if (!s_debouncedBt && (s_btLowSinceMs > 0) && (now - s_btLowSinceMs >= 2500)) {
        btMode = false;
        commsLog("info", "input_mode_changed_to_aux");
      }
    }
  }

  applyBtHardware(now);
  applySpeakerPower();
}

void powerSetMainRelay(bool on, PowerChangeReason reason) {
  const bool prevOn = relayOn || powerIsOn();
  relayRequested = on;
  if (safeModeActive) on = false;

  if (!on && prevOn) {
    btLastAuxMs = 0;
    btLowSinceMs = 0;
    btLossSinceMs = 0;
    btDetectionReset(millis());
  }

  if (!on) {
    relayOn = false;
    relayRequested = false;
    audioRelayOn = false;
    spkHwOn = false;
    btHwOn = false;
    btMode = false;
    smpsValidSince = 0;
    sleepTargetEpoch = 0;
    smpsSoftstartUntilMs = 0;
    qccProtectArmUntilMs = 0;

    stateSelfTestReset(); // Fully reset all setup state, override, and timers on power off
    runtimeBypassActive = false;
    smpsQualified = false;
    smpsUvTiming = false;
    smpsFault.active = false;
    alarmsSilenced = false;
    protectFaultLogged = false;
    qccProtectFaultLatched = false;
    qccProtectOk = true;
    qccProtectActiveLogged = false;

    // 1. Cut speaker protection first to protect speakers from pop
    powerHwSetSpeakerPins(false);
    gpio_set_level((gpio_num_t)SPEAKER_POWER_SWITCH_PIN, 0);

    // 2. Cut audio input relays
    powerHwSetRelayAudio(false);

    // 3. Cut SMPS main power relay unconditionally
    powerHwSetRelaySmps(false);
    gpio_set_level((gpio_num_t)RELAY_SMPS_PIN, RELAY_SMPS_ACTIVE_HIGH ? 0 : 1);

    // 4. Cut BT power
    btInitializing = false;
    btPowerOnMs = 0;
    btFailedPerm = false;
    powerHwSetBtPins(false);
    gpio_set_level((gpio_num_t)BT_ENABLE_PIN, 0);

    gaiaDisconnect();
  } else {
    btFailedPerm = false;
    btInitializing = false;
    btPowerOnMs = 0;
    btHwOn = false;
    qccProtectFaultLatched = false;
    qccProtectActiveLogged = false;
    powerHwSetBtPins(false);
    gpio_set_level((gpio_num_t)BT_ENABLE_PIN, 0);
  }

  const bool nowOn = relayOn;

  powerSetOn(on);
  notifyPowerChange(prevOn, nowOn, reason);

  if (on && !prevOn) {
    btDetectionReset(millis());
    powerSmpsStartSoftstart(SMPS_SOFTSTART_MS);
    smpsValidSince = 0;
    otpLatched = false;
    protectFaultLatched = false;
    qccProtectArmUntilMs = millis() + SMPS_SOFTSTART_MS + 2500U;

    stateSelfTestStart();
  }

  applyBtHardware(millis());
  commsForceTelemetry();
}

void powerSetAudioRelay(bool on) {
  audioRelayOn = on;
  powerHwSetRelayAudio(on);
}

bool powerGetAudioRelay() {
  return audioRelayOn;
}

bool powerMainRelay() { return relayOn; }
void powerRegisterStateListener(PowerStateListener listener) { powerListener = listener; }
PowerState powerCurrentState() { return relayOn ? PowerState::On : PowerState::Standby; }

void powerSetSpeakerPower(bool on) {
  spkPwr = on;
  stateSetSpeakerPowerOn(on);
  if (!on) {
    powerHwSetSpeakerPins(false);
    spkHwOn = false;
    protectFaultLogged = false;
  }
  applySpeakerPower();
  if (on && spkHwOn && powerIsOn() && !powerIsInitializing()) {
    commsLog("info", "speaker_protector_sensor_armed");
  }
}

bool powerGetSpeakerPower() { return spkPwr; }
bool powerSpeakerHwOn() { return spkHwOn; }
bool powerSpeakerDetectOk() { return powerHwReadSpkProtect(); }

void powerSetAlarmsSilenced(bool silenced) { alarmsSilenced = silenced; }
bool powerAlarmsSilenced() { return alarmsSilenced; }

void powerSetBtEnabled(bool en, bool persist) {
  btEn = en;
  if (persist) {
    stateSetBtEnabled(en);
  }
  if (powerIsOn() && !powerIsInitializing()) {
    tm1637ShowText(en ? "bt" : "aux");
  }
  uint32_t now = millis();

  if (en) {
    btLastAuxMs = 0;
    btLowSinceMs = 0;
    qccProtectFaultLatched = false;
    qccProtectActiveLogged = false;
    alarmsSilenced = false;
    if (powerIsOn()) {
      btInitializing = true;
      btPowerOnMs = now;
      btFailedPerm = false;
      gaiaResetConnectionState();
    }
  } else {
    if (qccProtectFaultLatched) {
      buzzStop();
    }
    qccProtectFaultLatched = false;
    qccProtectOk = true;
    qccProtectActiveLogged = false;
    qccProtectArmUntilMs = 0;
    btMode = false;
    btLowSinceMs = 0;
    btLastAuxMs = now;
    btInitializing = false;
    btPowerOnMs = 0;
    btFailedPerm = false;
    gaiaDisconnect();
  }

  applyBtHardware(now);

  if (en && btHwOn) {
    btMode = false;
    btLowSinceMs = 0;
    btLastAuxMs = now;
    qccProtectArmUntilMs = now + 2500U;
    qccProtectLastChangeMs = now;
    qccProtectOk = powerHwReadBtReady();
    if (powerIsOn() && !powerIsInitializing()) {
      commsLog("info", "qcc_power_detect_sensor_armed");
    }
  } else if (!en && powerIsOn() && !powerIsInitializing()) {
    commsLog("info", "qcc_power_disabled_sensor_disarmed");
  }
}

bool powerBtEnabled() { return btEn; }
bool powerBtMode() { return btMode; }

bool powerSpkProtectFault() { return protectFaultLatched; }

bool powerQccProtectFault() {
  if (!relayOn) return false;
  if (!btEn || !btHwOn) return false;
  if (btHardCycling) return false;
  if (powerSmpsSoftstartActive()) return false;
  if (powerIsInitializing()) return false;
#if FEAT_SMPS_PROTECT_ENABLE
  if (smpsFault.active) return false;
#endif
  if (millis() < qccProtectArmUntilMs) return false;
  return qccProtectFaultLatched;
}

const char* powerInputModeStr() { return btMode ? "bt" : "aux"; }
bool powerSmpsTripLatched() { return smpsFault.latched; }
bool powerSmpsHwFaultLatched() { return smpsFault.latched && smpsFault.cause == SmpsFaultCause::Hardware; }

void powerSmpsStartSoftstart(uint32_t msDelay) { smpsSoftstartUntilMs = millis() + msDelay; }
bool powerSmpsSoftstartActive() { return millis() < smpsSoftstartUntilMs; }
bool powerSmpsIsValid() {
  if (!relayOn || !smpsQualified || smpsFault.active) return false;
  if (powerSmpsSoftstartActive()) return false;
  if (smpsValidSince == 0) return false;
  return (millis() - smpsValidSince) >= 3000;
}

bool powerOtpFault() {
    return otpLatched;
}

void powerSetSleepTimer(uint32_t minutes) {
    if (minutes == 0) {
        sleepTargetEpoch = 0;
    } else {
        uint32_t currentEpoch = 0;
        if (sensorsGetUnixTime(currentEpoch)) {
            sleepTargetEpoch = currentEpoch + (minutes * 60);
        }
    }
}

uint32_t powerGetSleepRemainingMinutes() {
    if (sleepTargetEpoch == 0) return 0;
    uint32_t currentEpoch = 0;
    if (sensorsGetUnixTime(currentEpoch)) {
        if (sleepTargetEpoch > currentEpoch) {
            return (sleepTargetEpoch - currentEpoch) / 60;
        }
    }
    return 0;
}
