#pragma once

namespace protection {
struct Range {
  float min;
  float max;

  bool contains(double value) const { return value >= min && value <= max; }
};

inline constexpr Range smpsCut{45.0f, 64.0f};
inline constexpr Range smpsRecovery{46.0f, 65.0f};
inline constexpr Range smpsOvervoltage{60.0f, 85.0f};
inline constexpr Range standbyOvervoltage{12.5f, 14.5f};
inline constexpr Range standbyLow{2.0f, 4.3f};
inline constexpr Range standbyOffset{-0.5f, 0.5f};
inline constexpr Range otp{65.0f, 85.0f};
inline constexpr Range fanSetpoint{30.0f, 55.0f};
inline constexpr Range fanKp{0.5f, 10.0f};
inline constexpr Range fanKi{0.0f, 0.25f};
inline constexpr Range fanKd{0.0f, 5.0f};

inline bool validSmps(float cut, float recovery, float overvoltage) {
  return smpsCut.contains(cut) && smpsRecovery.contains(recovery) &&
         smpsOvervoltage.contains(overvoltage) && recovery - cut >= 1.0f &&
         overvoltage - recovery >= 1.0f;
}

inline bool validThermal(float setpoint, float cutoff) {
  return fanSetpoint.contains(setpoint) && otp.contains(cutoff) && cutoff - setpoint >= 10.0f;
}
} // namespace protection
