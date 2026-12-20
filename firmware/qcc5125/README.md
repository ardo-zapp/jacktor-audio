# QCC5125 Bluetooth integration

This directory currently contains documentation only. The checkout includes the ESP32 side of the GAIA connection. It contains no Qualcomm ADK project, QCC5125 binary or codec configuration. The amplifier build and upload commands target the ESP32.

## 1. Repository layout

| Source | Role |
| --- | --- |
| [config.h](../amplifier/include/config.h) | Target name, MAC address, SPP PIN and service channel |
| [gaia.cpp](../amplifier/src/driver/gaia.cpp) | ESP32 Bluetooth connection, GAIA traffic and transmit power |
| [power.cpp](../amplifier/src/power/power.cpp) | QCC power enable and runtime recovery |
| [state.cpp](../amplifier/src/state/state.cpp) | Step 5 of the amplifier self-test |

Codec availability and audio routing depend on the firmware already installed on the Bluetooth module.

## 2. Hardware Pinout & Inter-Subsystem Control

The ESP32 controls the QCC5125. Android receives its status through amplifier telemetry.

| Function | ESP32 GPIO | Direction | Description |
| :--- | :---: | :---: | :--- |
| **QCC Power Enable** | `GPIO 4` | Output | Master power gate for the QCC5125 module. Driven HIGH during system power-up. |
| **QCC Power Detect** | `GPIO 5` | Input | Status feedback from QCC5125 LDO. If LOW after power sequence, ECU triggers `E-04` alarm. |
| **GAIA SPP Bridge** | Bluetooth RFCOMM | Bi-Directional | Serial Port Profile (SPP) channel used by ESP32 to monitor codecs and issue GAIA commands. |

### Safety Finite State Machine (FSM) Integration:
- GPIO 4 controls power. GPIO 5 reports readiness. The runtime recovery routine cycles the enable signal if readiness drops.
- Step 5 waits up to 3.5 seconds for GPIO 5 readiness. A timeout reports `E-04`. The diagnostic override is limited to Bluetooth failures.
- Board-specific values can override `config.h` in the generated `include/config_local.h`. Leave `QCC_BT_SPP_PIN` empty for a module without a PIN.
- The ESP32 requests +3 to +9 dBm during connection and −12 to −9 dBm after three stable seconds.

## 3. Development & Toolchain Requirements (When Available)

When firmware source packages are published to this repository, building and flashing will require:

1. **Qualcomm MDE (Model Development Environment)**: Integrated development environment for QCC51xx / QCC30xx series.
2. **Qualcomm Audio Development Kit (ADK)**: Version 20.x or newer with Kymera audio framework.
3. **Hardware Programmer**: Qualcomm TRBI200 or USB-SPI debug programmer connected to the module's SPI debug test points (PIO SPI / CS, CLK, MISO, MOSI).
4. **Qualcomm BlueSuite / TestFlash**: Utility suite for reading/writing configuration NVRAM (PSKeys / MIB keys) and Bluetooth Device Address (BD_ADDR).

---

## 4. Documentation & References

- [Amplifier ECU Firmware Documentation](../amplifier/README.md)
- [System Error Codes & Hardware Alarms](../../docs/ERROR_CODES.md)
- [Android Control Panel Launcher](../../panel/launcher/README.md)
