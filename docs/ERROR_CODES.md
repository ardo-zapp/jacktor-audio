# Amplifier diagnostics

The display code and `hz1.errors[]` are separate signals. Some setup failures appear only in `setup_progress` or `setup_report`. The table distinguishes those from persistent telemetry.

| Reference | Firmware indication | Meaning |
| --- | --- | --- |
| E-01 | `SMPS_SENSOR_FAULT` on an SMPS sensor trip | Missing or invalid ADS1115 sample. The initial Step 2 check can fail before an SMPS fault is latched. |
| E-02 | `SMPS_HW_FAULT` | GPIO 15 active LOW or failure to establish the SMPS relay output on GPIO 14. |
| E-03 | `SPEAKER_PROTECT_FAIL` when latched | Speaker protection on GPIO 35, checked after 10 seconds (+500 ms runtime grace margin). A runtime trip isolates the speaker without rewriting the stored preference. |
| E-04 | `QCC_POWER_FAIL` during a confirmed power-detect fault | GPIO 5 LOW blocks GAIA. Step 5 also uses E-04 for connection failure. QCC5125 shares the ESP32 standby/logic rail. |
| E-05 | `SENSOR_FAIL` | A required DS18B20 reading failed past the 4-miss debounce, returned 85 °C (guarded power-on reset), or expired past the 6-second TTL. The fan runs at 100%. |
| E-06 | Setup warning | Missing DS3231. The RTC temperature cannot substitute for a DS18B20 reading. |
| E-07 | GAIA diagnostic | No dedicated timeout string in `errors[]`. Step 5 currently uses E-04. |
| E-08 | `OVER_TEMP_FAULT` | The hottest valid thermal sensor reached the configured OTP threshold. |
| E-09 | `SMPS_LOW_VOLTAGE` | SMPS startup failed voltage qualification or the active rail fell below the cutoff. Standby voltage never triggers UVLO. |

E-05 through E-08 are diagnostic references. The current setup paths do not emit separate display codes for them. Additional array entries include `SMPS_OVERVOLTAGE`, `STBY_OVERVOLTAGE` and `MAINTENANCE_DUE`.

## Fault lifetime

The startup qualification window runs from 1.5 to 4.5 seconds after GPIO 14 reads HIGH. Three distinct consecutive valid samples must reach recovery voltage with GPIO 15 clear. Default cutoff and recovery are 50 V and 52 V; default over-voltage thresholds are 80 V (`SMPS_OV_V`) and 85 V (`SMPS_HARD_OV_V`). The firmware uses validated NVS settings. Inspect `hz1.smps.fault` for `cause`, `latched`, `active` and `phase`. Power-off clears active status while retaining the trip cause.

A power-on request with `bypass: true` logs skipped failures as warnings for that session. A failed diagnostic can still appear in the test report. Inspect `hz1.states.on` and `hz1.states.initializing` for runtime state. Speaker isolation and thermal fan override remain available. Power-off clears the bypass.
