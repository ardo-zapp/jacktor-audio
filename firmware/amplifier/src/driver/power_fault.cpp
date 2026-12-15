#include "power_fault.h"

const char* smpsFaultCauseName(SmpsFaultCause cause) {
  switch (cause) {
    case SmpsFaultCause::Hardware: return "hardware";
    case SmpsFaultCause::Undervoltage: return "undervoltage";
    case SmpsFaultCause::Overvoltage: return "overvoltage";
    case SmpsFaultCause::Sensor: return "sensor";
    case SmpsFaultCause::None: return "none";
  }
  return "none";
}

const char* smpsFaultPhaseName(SmpsFaultPhase phase) {
  switch (phase) {
    case SmpsFaultPhase::Startup: return "startup";
    case SmpsFaultPhase::Runtime: return "runtime";
    case SmpsFaultPhase::Standby: return "standby";
  }
  return "standby";
}

const char* smpsFaultError(SmpsFaultCause cause) {
  switch (cause) {
    case SmpsFaultCause::Hardware: return "SMPS_HW_FAULT";
    case SmpsFaultCause::Undervoltage: return "SMPS_LOW_VOLTAGE";
    case SmpsFaultCause::Overvoltage: return "SMPS_OVERVOLTAGE";
    case SmpsFaultCause::Sensor: return "SMPS_SENSOR_FAULT";
    case SmpsFaultCause::None: return nullptr;
  }
  return nullptr;
}
