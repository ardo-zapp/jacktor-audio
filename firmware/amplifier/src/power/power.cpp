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
static bool btIdleOff = false;
static uint32_t btLastAuxMs = 0;
static bool btInitializing = false;
static uint32_t btPowerOnMs = 0;
static bool btFailedPerm = false;
static bool btHardCycling = false;
static uint32_t btHardCycleStartMs = 0;

static bool smpsChargeComplete = false;
static bool smpsFaultPending = false;
static uint32_t smpsFaultSinceMs = 0;
static bool systemFaultLatched = false;
static bool sensorFaultActive = false;
static uint32_t sensorStartupMs = 0;
static bool sensorsWarmedUp = false;
static uint32_t smpsValidSince = 0;
static SmpsFaultState smpsFault;
static bool smpsQualified = false;
static bool smpsUvTiming = false;
static uint32_t smpsUvSinceMs = 0;
static uint8_t smpsOvCount = 0;
static uint32_t smpsOvSampleAtMs = 0;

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
static BtEdge pendingEdge{}, stableEdge{};
static uint32_t previousPulse, blinkPeriod;

static void btDetectionReset(uint32_t now) {
  powerHwResetEdges();
  stableEdge = pendingEdge = {now, powerHwReadBtStatus()};
  previousPulse = 0;
  blinkPeriod = 2000;
  btMode = false;
  btLastAuxMs = now;
}

static void acceptStableEdge(uint32_t now) {
  if (pendingEdge.on == stableEdge.on || now - pendingEdge.ms < 30) return;
  const uint32_t pulse = pendingEdge.ms - stableEdge.ms;
  stableEdge = pendingEdge;
  if (pulse >= 100 && pulse <= 3000) {
    if (previousPulse) {
      blinkPeriod = previousPulse + pulse;
      btMode = false;
    }
    previousPulse = pulse;
  } else previousPulse = 0;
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
  systemFaultLatched = false;
  smpsQualified = true;
  smpsFault = {};
  smpsUvTiming = false;
  smpsOvCount = 0;
  smpsOvSampleAtMs = 0;
}

SmpsFaultState powerGetSmpsFault() { return smpsFault; }

void powerIsolateSpeaker() {
  powerHwSetSpeakerPins(false);
  spkHwOn = false;
  protectFaultLatched = true;
}

void powerTripSmps(SmpsFaultCause cause) {
  if (runtimeBypassActive) {
    if (smpsFault.latched && smpsFault.active && smpsFault.cause == cause) return;
    const char* message = smpsFaultError(cause);
    smpsFault = {cause, true, true, powerIsInitializing() ? SmpsFaultPhase::Startup : SmpsFaultPhase::Runtime};
    powerHwSetSpeakerPins(false);
    spkHwOn = false;
    stateSetLastFault(message);
    if (powerIsInitializing() && stateSelfTestGetCurrentStep() == 3) {
      stateSelfTestAbortSmps(message, nullptr);
    } else {
      const auto smpsSample = sensorsGetVoltage(ADS_CHANNEL_SMPS);
      char warnDiag[96];
      snprintf(warnDiag, sizeof(warnDiag), "%s (BYPASS: v_smps=%.2fV)",
               message ? message : "smps_fault", smpsSample.volts);
      commsLog("warn", warnDiag);
    }
    return;
  }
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
  const auto smpsSample = sensorsGetVoltage(ADS_CHANNEL_SMPS);
  const int gpio15Raw = powerHwReadSmpsFaultRaw();
  char diag[96];
  snprintf(diag, sizeof(diag), "%s (gpio15=%d, v_smps=%.2fV)",
           message ? message : "smps_fault", gpio15Raw, smpsSample.volts);
  commsLog("error", diag);
}

static bool checkSmpsRuntime(uint32_t now) {
  if (!powerIsOn() || !smpsQualified) return false;
  if (!powerHwSmpsOn()) {
    powerTripSmps(SmpsFaultCause::Hardware);
    return true;
  }
  const auto sample = sensorsGetVoltage(ADS_CHANNEL_SMPS);
  if (sample.status == VoltageSampleStatus::Valid && sample.volts > SMPS_HARD_OV_V) {
    powerTripSmps(SmpsFaultCause::Overvoltage);
    return true;
  }
  if (powerSmpsSoftstartActive()) {
    smpsUvTiming = false;
    smpsOvCount = 0;
    powerSmpsFaultConfirmed(false, now);
    return false;
  }
  if (powerSmpsFaultConfirmed(powerHwReadSmpsFault(), now)) {
    powerTripSmps(SmpsFaultCause::Hardware);
  } else if (sample.status != VoltageSampleStatus::Valid) {
    smpsOvCount = 0;
    powerTripSmps(SmpsFaultCause::Sensor);
  } else if (sample.volts > stateSmpsOvThresh()) {
    if (sample.sampledAtMs != smpsOvSampleAtMs) {
      smpsOvSampleAtMs = sample.sampledAtMs;
      if (++smpsOvCount >= 4) {
        powerTripSmps(SmpsFaultCause::Overvoltage);
        return true;
      }
    }
    return false;
  } else {
    smpsOvCount = 0;
    if (sample.volts < stateSmpsCutoffV()) {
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
    } else if (now - smpsUvSinceMs >= SMPS_RUNTIME_UV_MS) {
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
  }
  return true;
}

static bool btBlockedByFault() {
  return !runtimeBypassActive &&
         (systemFaultLatched || sensorFaultActive || smpsFault.latched || smpsFault.active ||
          protectFaultLatched || otpLatched);
}

static void applyBtHardware(uint32_t now) {
  const bool standby = !powerIsOn();
  const bool blocked = btBlockedByFault();
  if (blocked || standby) {
    btHardCycling = false;
    btInitializing = false;
    btPowerOnMs = 0;
  }
  if (btHardCycling) return;
  const bool shouldPowerQcc = powerIsOn() && !blocked && btEn && !safeModeActive;
  if (shouldPowerQcc != btHwOn) {
    powerHwSetBtPins(shouldPowerQcc);
    btHwOn = shouldPowerQcc;
    btDetectionReset(now);
    if (!shouldPowerQcc) gaiaDisconnect();
    commsLog("info", shouldPowerQcc ? "gpio4_enabled_running" :
             standby ? "gpio4_disabled_standby" :
             blocked ? "gpio4_disabled_system_fault" : "gpio4_disabled_user_off");
    if (shouldPowerQcc) {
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
  if (sensorsTemperatureFault() || otpLatched) {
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
  if (powerIsOn()) return;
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
  return false;
}

void powerClearBtFailedPerm() {
  btFailedPerm = false;
}

void powerSetBtFailedPerm(bool failed) {
  (void)failed;
  btFailedPerm = false;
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
  smpsOvCount = 0;
  smpsOvSampleAtMs = 0;
  smpsChargeComplete = false;
  smpsFaultPending = false;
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

  smpsValidSince = millis();
  qccProtectArmUntilMs = millis() + 2500U;
  qccProtectLastChangeMs = millis();
  qccProtectOk = powerHwReadBtReady();

  btLastAuxMs = millis();

  applyRelay(true);
  applyBtHardware(millis());
  applySpeakerPower();
}

void powerApplyBtHardware() {
  applyBtHardware(millis());
}

void powerHardCycleBt() {
  if (!powerIsOn() || !btEn || safeModeActive || btBlockedByFault()) return;
  powerHwSetBtPins(false);
  btHwOn = false;
  btHardCycleStartMs = millis();
  btDetectionReset(btHardCycleStartMs);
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
  sensorStartupMs = now;
  btLastAuxMs = now;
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

void powerTick(uint32_t now) {
  float currentTemp = getHeatsinkC();

  static bool temperatureMissing = false;
  // Allow initial DS18B20 conversion and ADS1115 startup before judging missing data.
  if (now - sensorStartupMs >= 2500U) sensorsWarmedUp = true;
  const bool tempFault = sensorsTemperatureFault();
  const bool missing = powerIsOn() && tempFault;
  const auto standby = sensorsGetVoltage(ADS_CHANNEL_STBY);
  const bool standbyOv = standby.status == VoltageSampleStatus::Valid &&
                         standby.volts > stateStbyOvThresh();
  sensorFaultActive = standbyOv || (sensorsWarmedUp && (tempFault ||
      sensorsGetVoltage(ADS_CHANNEL_SMPS).status != VoltageSampleStatus::Valid));
  if (missing && !temperatureMissing) commsLog("warn", "temperature_sensor_unavailable");
  temperatureMissing = missing;
  if (missing) powerHwSetFanDuty(1023);
  if (checkSmpsRuntime(now) && !runtimeBypassActive) return;

  spkHwOn = powerHwSpeakerOn();
#if FEAT_SPK_PROTECT_ENABLE
  if (spkHwOn && !protectFaultLatched &&
      !(powerIsInitializing() && stateSelfTestGetCurrentStep() == 4) &&
      now - powerHwSpeakerOnSince() >= (SPK_PROTECT_ARM_MS + SPK_PROTECT_GRACE_MS)) {
    if (!powerHwReadSpkProtect()) {
      powerHwSetSpeakerPins(false);
      spkHwOn = false;
      protectFaultLatched = true;
      applyBtHardware(now);
      stateSetLastFault("speaker_protector_trip");
      commsLog(runtimeBypassActive ? "warn" : "error", "speaker_protector_fault_gpio35_low");
      commsForceTelemetry();
    } else if (!protectFaultLogged) {
      protectFaultLogged = true;
      commsLog("info", "speaker_protector_active_gpio35_ok");
    }
  }
#endif

  if (powerIsOn() && !std::isnan(currentTemp) && currentTemp >= stateOtpThresh() && !otpLatched) {
    otpLatched = true;
    if (!runtimeBypassActive) powerSetMainRelay(false, PowerChangeReason::Command);
    else powerHwSetSpeakerPins(false);
    powerHwSetFanDuty(1023);
    stateSetLastFault("over_temperature");
    commsLog(runtimeBypassActive ? "warn" : "error", "over_temperature");
    return;
  }

  if (btHardCycling && now - btHardCycleStartMs >= 1000) btHardCycling = false;
  applyBtHardware(now);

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
              commsLog(runtimeBypassActive ? "warn" : "error", "emergency_mute_abnormal_temp_rise");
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
  }

  if (sleepTargetEpoch > 0 && powerIsOn()) {
      uint32_t currentEpoch = 0;
      if (sensorsGetUnixTime(currentEpoch) && currentEpoch >= sleepTargetEpoch) {
          sleepTargetEpoch = 0;
          powerSetMainRelay(false, PowerChangeReason::Command);
      }
  }

  static bool standbyWarned = false;
  if (powerIsOn() && standbyOv && !runtimeBypassActive) {
    powerSetMainRelay(false, PowerChangeReason::SystemFault);
    stateSetLastFault("ov_stby");
    commsLog("error", "standby_overvoltage");
    buzzStop();
    buzzPattern(BuzzPatternId::SMPS_ERROR);
    return;
  }
  if (standbyOv && !standbyWarned) commsLog("warn", "standby_overvoltage");
  standbyWarned = standbyOv;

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

  // Runtime QCC Power Detect Monitoring (GPIO 5) with Always-On Auto-Recovery
  static uint32_t lastQccRecoveryMs = 0;
  const bool qccIsHwOn = powerIsOn() && btEn && btHwOn && !btHardCycling;
  if (qccIsHwOn) {
    bool qccReady = powerHwReadBtReady();
    if (!qccProtectActiveLogged && qccReady) {
      qccProtectActiveLogged = true;
      qccProtectFaultLatched = false;
      commsLog("info", "qcc_power_detect_active_gpio5_high");
    }
    const bool qccMonitorAllowed = (qccProtectArmUntilMs > 0) && (now >= qccProtectArmUntilMs);
    if (qccMonitorAllowed) {
      if (qccReady != qccProtectOk) {
        qccProtectOk = qccReady;
        qccProtectLastChangeMs = now;
      } else if (!qccProtectOk && (now - qccProtectLastChangeMs >= 1000U)) {
        // QCC5125 internal auto-shutdown or drop detected while GPIO 4 is HIGH -> auto-recover
        if (stateSelfTestGetStatus() != SelfTestStatus::RUNNING &&
            (lastQccRecoveryMs == 0 || (now - lastQccRecoveryMs >= 10000U))) {
          lastQccRecoveryMs = now;
          qccProtectLastChangeMs = now;
          qccProtectActiveLogged = false;
          commsLog("warn", "qcc_gpio5_low_auto_recovery_pulse");
          gaiaResetConnectionState();
          powerHardCycleBt();
        }
      }
    } else {
      qccProtectOk = qccReady;
      qccProtectLastChangeMs = now;
    }
  } else {
    qccProtectOk = true;
  }

  if (btHwOn && !btHardCycling) {
    const bool before = btMode;
    BtEdge edge;
    for (int i = 0; i < 32 && powerHwPopEdge(edge); ++i) {
      acceptStableEdge(edge.ms);
      pendingEdge = edge;
    }
    now = millis();
    acceptStableEdge(now);
    const uint32_t steady = now - stableEdge.ms;
    if (stableEdge.on && pendingEdge.on && powerHwReadBtStatus() &&
        steady >= 3 * blinkPeriod && powerHwReadBtReady()) btMode = true;
    if ((!stableEdge.on && steady >= 2500) || !powerHwReadBtReady()) btMode = false;
    if (before != btMode) commsLog("info", btMode ? "input_mode_bt" : "input_mode_aux");
    btIdleOff = false;
    btLastAuxMs = now;
  } else {
    btIdleOff = false;
  }

  applyBtHardware(now);
  applySpeakerPower();
}

void powerSetMainRelay(bool on, PowerChangeReason reason) {
  const bool prevOn = powerIsOn();
  if (safeModeActive) on = false;
  if (on && prevOn) return;
  relayRequested = on;
  if (!on) {
    relayOn = false;
    relayRequested = false;
    audioRelayOn = false;
    spkHwOn = false;
    smpsValidSince = 0;
    sleepTargetEpoch = 0;
    smpsChargeComplete = false;
    smpsFaultPending = false;
    if (reason == PowerChangeReason::SystemFault) systemFaultLatched = true;

    stateSelfTestReset(); // Fully reset all setup state, override, and timers on power off
    runtimeBypassActive = false;
    smpsQualified = false;
    smpsUvTiming = false;
    smpsOvCount = 0;
    smpsOvSampleAtMs = 0;
    smpsFault.active = false;
    alarmsSilenced = false;
    protectFaultLogged = false;

    // 1. Cut speaker protection first to protect speakers from pop
    powerHwSetSpeakerPins(false);
    gpio_set_level((gpio_num_t)SPEAKER_POWER_SWITCH_PIN, 0);

    // 2. Cut audio input relays
    powerHwSetRelayAudio(false);

    // 3. Cut SMPS main power relay unconditionally
    powerHwSetRelaySmps(false);
    gpio_set_level((gpio_num_t)RELAY_SMPS_PIN, RELAY_SMPS_ACTIVE_HIGH ? 0 : 1);

    // 4. Cut QCC5125 Bluetooth power & disconnect GAIA SPP
    btHardCycling = false;
    btInitializing = false;
    btHwOn = false;
    btPowerOnMs = 0;
    qccProtectArmUntilMs = 0;
    gaiaDisconnect();
    powerHwSetBtPins(false);

  } else {
    btIdleOff = false;
    btFailedPerm = false;
  }

  powerSetOn(on);
  notifyPowerChange(prevOn, powerIsOn(), reason);

  if (on && !prevOn) {
    // Keep GPIO4 inhibited on a normal retry until Step 3 requalifies the supply.
    if (otpLatched || protectFaultLatched || qccProtectFaultLatched) systemFaultLatched = true;
    qccProtectFaultLatched = false;
    smpsValidSince = 0;
    otpLatched = false;
    protectFaultLatched = false;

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
  btIdleOff = false;
  if (!en) btHardCycling = false;
  if (persist) {
    stateSetBtEnabled(en);
  }
  if (powerIsOn() && !powerIsInitializing()) {
    tm1637ShowText(en ? "bt" : "aux");
  }
  uint32_t now = millis();

  if (en) {
    btLastAuxMs = 0;
    qccProtectFaultLatched = false;
    qccProtectActiveLogged = false;
    alarmsSilenced = false;
    if (powerIsOn() && !btBlockedByFault()) {
      btInitializing = true;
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
    btLastAuxMs = now;
    btInitializing = false;
    btPowerOnMs = 0;
    btFailedPerm = false;
    gaiaDisconnect();
  }

  applyBtHardware(now);

  if (en && btHwOn) {
    btMode = false;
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
  return qccProtectFaultLatched;
}

const char* powerInputModeStr() { return btMode ? "bt" : "aux"; }
bool powerSmpsTripLatched() { return smpsFault.latched; }
bool powerSmpsHwFaultLatched() { return smpsFault.latched && smpsFault.cause == SmpsFaultCause::Hardware; }

bool powerSmpsFaultConfirmed(bool rawFault, uint32_t nowMs) {
  if (!rawFault) {
    smpsFaultPending = false;
    return false;
  }
  if (!smpsFaultPending) {
    smpsFaultSinceMs = nowMs;
    smpsFaultPending = true;
    return false;
  }
  return (nowMs - smpsFaultSinceMs) >= SMPS_START_FAULT_DEBOUNCE_MS;
}

bool powerSmpsSoftstartActive() {
  if (smpsChargeComplete || !powerHwSmpsOn()) return false;
  // Latch expiration so a millis() rollover cannot reopen the UV grace window.
  smpsChargeComplete = millis() - powerHwSmpsOnSince() >= SMPS_SOFTSTART_MS;
  return !smpsChargeComplete;
}
bool powerSmpsIsValid() {
  if (!relayOn || !smpsQualified || smpsFault.active) return false;
  if (powerSmpsSoftstartActive()) return false;
  if (smpsValidSince == 0) return false;
  return (millis() - smpsValidSince) >= SMPS_VALID_DELAY_MS;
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
