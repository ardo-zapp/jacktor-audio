#pragma once
#include <cstdint>

enum class SmpsFaultCause : uint8_t { None, Hardware, Undervoltage, Overvoltage, Sensor };
enum class SmpsFaultPhase : uint8_t { Standby, Startup, Runtime };

struct SmpsFaultState {
  SmpsFaultCause cause = SmpsFaultCause::None;
  bool latched = false;
  bool active = false;
  SmpsFaultPhase phase = SmpsFaultPhase::Standby;
};

const char* smpsFaultCauseName(SmpsFaultCause cause);
const char* smpsFaultPhaseName(SmpsFaultPhase phase);
const char* smpsFaultError(SmpsFaultCause cause);
