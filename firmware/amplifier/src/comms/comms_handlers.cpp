#include "comms_handlers.h"
#include "comms_internal.h"
#include "comms_telemetry.h"
#include "config.h"
#include "state.h"
#include "power.h"
#include "sensors.h"
#include "analyzer.h"
#include "buzzer.h"
#include "main.h"
#include "gaia.h"

#include "cJSON.h"
#include <algorithm>
#include <vector>
#include <cmath>
#include <cstring>

static void executeTempScan() {
    if (!sensorsRequestTempScan()) sendAckErr("temp_scan", "unavailable");
}

static void sendTempScanResult(const TempSensorScanResult& result) {
    const auto& devs = result.devices;
    const size_t count = result.count;
    cJSON *resp = cJSON_CreateObject();
    cJSON_AddStringToObject(resp, "type", "temp_scan_result");
    cJSON_AddBoolToObject(resp, "success", true);

    cJSON *arr = cJSON_CreateArray();
    cJSON_AddItemToObject(resp, "devices", arr);
    for (size_t i = 0; i < count; i++) {
        cJSON *d = cJSON_CreateObject();
        char romHex[24];
        snprintf(romHex, sizeof(romHex), "%016llX", (unsigned long long)devs[i].rom);
        cJSON_AddStringToObject(d, "rom", romHex);
        if (!std::isnan(devs[i].tempC)) {
            cJSON_AddNumberToObject(d, "temp", roundf(devs[i].tempC * 10.0f) / 10.0f);
        } else {
            cJSON_AddNullToObject(d, "temp");
        }
        const char *roleStr = "unassigned";
        if (devs[i].role == TEMP_ROLE_CLASS_AB) roleStr = "class_ab";
        else if (devs[i].role == TEMP_ROLE_CLASS_D) roleStr = "class_d";
        else if (devs[i].role == TEMP_ROLE_SMPS) roleStr = "smps";
        cJSON_AddStringToObject(d, "role", roleStr);
        cJSON_AddItemToArray(arr, d);
    }

    cJSON *assigned = cJSON_CreateObject();
    cJSON_AddItemToObject(resp, "assigned", assigned);
    char buf[24];
    snprintf(buf, sizeof(buf), "%016llX", (unsigned long long)sensorsGetRomClassAB());
    cJSON_AddStringToObject(assigned, "class_ab", buf);
    snprintf(buf, sizeof(buf), "%016llX", (unsigned long long)sensorsGetRomClassD());
    cJSON_AddStringToObject(assigned, "class_d", buf);
    snprintf(buf, sizeof(buf), "%016llX", (unsigned long long)sensorsGetRomSmps());
    cJSON_AddStringToObject(assigned, "smps", buf);

    char *out = cJSON_PrintUnformatted(resp);
    if (out) {
        if (takeUartTxMutex(pdMS_TO_TICKS(500))) {
            debugSerial.println(out);
            giveUartTxMutex();
        }
        free(out);
    }
    cJSON_Delete(resp);
}

static TempSensorRole parseRoleStr(const char* s) {
    if (s && (equalsIgnoreCase(s, "ab") || equalsIgnoreCase(s, "stereo"))) return TEMP_ROLE_CLASS_AB;
    if (s && (equalsIgnoreCase(s, "d") || equalsIgnoreCase(s, "sub"))) return TEMP_ROLE_CLASS_D;
    if (s && equalsIgnoreCase(s, "smps")) return TEMP_ROLE_SMPS;
    return TEMP_ROLE_COUNT;
}

static void executeTempAssign(const char* roleStr, const char* romHex) {
    if (!romHex || strlen(romHex) != 16 || strspn(romHex, "0123456789abcdefABCDEF") != 16 ||
        !sensorsAssignTempRom(parseRoleStr(roleStr), strtoull(romHex, nullptr, 16))) {
        sendAckErr("temp_assign", "invalid_or_duplicate_rom");
        return;
    }
    sendAckOkBool("temp_assign", true, false);
    executeTempScan();
    forceTel = true;
}

static void executeTempSwap(const char* r1Str, const char* r2Str) {
    TempSensorRole r1 = parseRoleStr(r1Str);
    TempSensorRole r2 = parseRoleStr(r2Str);
    if (!sensorsSwapTempRoles(r1, r2)) {
        sendAckErr("temp_swap", "invalid_roles");
        return;
    }
    sendAckOkBool("temp_swap", true, false);
    executeTempScan();
    forceTel = true;
}

void handleShellCommand(const std::string& line) {
    stateTakeStorageError();
    if (line.empty()) return;
    ledRxPulse();

    if (equalsIgnoreCase(line.c_str(), "help") || line == "?") {
        debugSerial.println("--- Jacktor Service Shell ---");
        debugSerial.println("stats    : Show runtime stats");
        debugSerial.println("reboot   : Restart ESP32");
        debugSerial.println("pwr on/off: Toggle power");
        debugSerial.println("calibrate: Calibrate ADC bias");
        debugSerial.println("scan     : Scan I2C bus");
        debugSerial.println("GAIA Bluetooth Commands:");
        debugSerial.println("  play, pause, stop, next, prev, volup, voldown");
        debugSerial.println("  battery, rssi, apiver, appver, getbtname, getbtpin, setbtname, setbtpin");
        debugSerial.println("  getpreset, setpreset <0-6>, getvolume, changevolume <0-127>");
        debugSerial.println("  getbass, setbass, get3d, set3d, getusereq, setusereq, geteqparam, seteqparam");
        debugSerial.println("  getdevicename, setdevicename, getbootmode, setbootmode, getmoduleid, getpeeraddress");
        debugSerial.println("  getcodec, setcodec, getpower, setpower, getpio, setpio, getaudiosrc, setaudiosrc");
        debugSerial.println("  getpromptlang, setpromptlang, getspeech, setspeech, getdataendpoint, setdataendpoint");
        debugSerial.println("  enterpairing, reboot, factoryreset, deletepdl, playtone, getled, setled");
    } else if (equalsIgnoreCase(line.c_str(), "stats")) {
        char buf[128];
        snprintf(buf, sizeof(buf), "Uptime: %lu mins | Peak: %.1fC | Fault: %s",
                 (unsigned long)stateGetTotalMinutes(), stateGetPeakTemp(), stateGetLastFault());
        debugSerial.println(buf);
        sendStatsReport();
    } else if (equalsIgnoreCase(line.c_str(), "reboot") || equalsIgnoreCase(line.c_str(), "reset")) {
        debugSerial.println("Rebooting...");
        stateRequestReboot(100);
    } else if (equalsIgnoreCase(line.c_str(), "qcc_reboot") || equalsIgnoreCase(line.c_str(), "qcc-reboot")) {
        gaiaSendCommand(CMD_DEVICE_RESET);
        debugSerial.println("QCC5125 Reboot Triggered");
    } else if (line == "pwr-on" || line == "pwr on" || line == "pwr-on -b" || line == "pwr on -b" || line == "pwr-on --bypass" || line == "pwr on --bypass") {
        bool bypass = (line.find("--bypass") != std::string::npos || line.find(" -b") != std::string::npos);
        if (bypass) {
            powerSetRuntimeBypass(true);
            debugSerial.println("Power ON (Runtime Bypass)");
        } else {
            debugSerial.println("Power ON");
        }
        powerSetMainRelay(true, PowerChangeReason::Command);
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "pwr off") || line == "pwr-off") {
        powerSetMainRelay(false, PowerChangeReason::Command);
        debugSerial.println("Power OFF");
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "spk-on") || equalsIgnoreCase(line.c_str(), "spk on") || equalsIgnoreCase(line.c_str(), "spk-pwr-on")) {
        powerSetSpeakerPower(true);
        debugSerial.println("Speaker Protector ON");
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "spk-off") || equalsIgnoreCase(line.c_str(), "spk off") || equalsIgnoreCase(line.c_str(), "spk-pwr-off")) {
        powerSetSpeakerPower(false);
        debugSerial.println("Speaker Protector OFF");
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "bt-on") || equalsIgnoreCase(line.c_str(), "bt on")) {
        powerSetBtEnabled(true);
        debugSerial.println("Bluetooth ON");
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "bt-off") || equalsIgnoreCase(line.c_str(), "bt off")) {
        powerSetBtEnabled(false);
        debugSerial.println("Bluetooth OFF");
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "audio-on") || line == "audio-relay-on") {
        powerSetAudioRelay(true);
        debugSerial.println("Audio Relay ON");
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "audio-off") || line == "audio-relay-off") {
        powerSetAudioRelay(false);
        debugSerial.println("Audio Relay OFF");
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "smps-on")) {
        stateSetSmpsBypass(false);
        debugSerial.println("SMPS Protection ON");
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "smps-off")) {
        sendAckErr("smps_bypass", "protection_required");
    } else if (line.rfind("smps-cutoff", 0) == 0) {
        float v = 0.0f;
        if (sscanf(line.c_str(), "smps-cutoff %f", &v) == 1) {
            cJSON* cutoff = cJSON_CreateNumber(v);
            handleCmdSmpsCut(cutoff);
            cJSON_Delete(cutoff);
        } else {
            sendAckErr("smps_cut", "invalid");
        }
    } else if (equalsIgnoreCase(line.c_str(), "fan-auto")) {
        stateSetFanMode(FanMode::AUTO);
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "fan-custom")) {
        stateSetFanMode(FanMode::CUSTOM);
        forceTel = true;
    } else if (line.rfind("fan-duty", 0) == 0) {
        int duty = 0;
        if (sscanf(line.c_str(), "fan-duty %d", &duty) == 1) {
            duty = std::clamp(duty, 0, 1023);
            stateSetFanCustomDuty((uint16_t)duty);
            forceTel = true;
        }
    } else if (line.rfind("sleep", 0) == 0) {
        int mins = 0;
        if (sscanf(line.c_str(), "sleep %d", &mins) == 1 && mins >= 0) {
            powerSetSleepTimer((uint16_t)mins);
            forceTel = true;
        }
    } else if (line.rfind("ana-mode", 0) == 0) {
        char mBuf[16] = "";
        if (sscanf(line.c_str(), "ana-mode %15s", mBuf) == 1) {
            analyzerSetMode(mBuf);
            analyzerSaveToNvs();
            sendAnalyzerSnapshot("set");
            forceTel = true;
        }
    } else if (line.rfind("ana-bands", 0) == 0) {
        int b = 0;
        if (sscanf(line.c_str(), "ana-bands %d", &b) == 1) {
            analyzerSetBands((uint8_t)b);
            analyzerSaveToNvs();
            sendAnalyzerSnapshot("set");
            forceTel = true;
        }
    } else if (equalsIgnoreCase(line.c_str(), "ana-get")) {
        sendAnalyzerSnapshot("get");
    } else if (line.rfind("l-gain", 0) == 0 || line.rfind("gain-l", 0) == 0) {
        float val = 1.0f;
        if (sscanf(line.c_str(), "%*s %f", &val) == 1) {
            analyzerSetGainL(val);
            sendAnalyzerSnapshot("set_params");
            forceTel = true;
        }
    } else if (line.rfind("r-gain", 0) == 0 || line.rfind("gain-r", 0) == 0) {
        float val = 1.0f;
        if (sscanf(line.c_str(), "%*s %f", &val) == 1) {
            analyzerSetGainR(val);
            sendAnalyzerSnapshot("set_params");
            forceTel = true;
        }
    } else if (line.rfind("gain ", 0) == 0) {
        float val = 1.0f;
        if (sscanf(line.c_str(), "gain %f", &val) == 1) {
            analyzerSetGainL(val);
            analyzerSetGainR(val);
            sendAnalyzerSnapshot("set_params");
            forceTel = true;
        }
    } else if (line.rfind("l-noise", 0) == 0 || line.rfind("noise-l", 0) == 0) {
        float val = 0.0f;
        if (sscanf(line.c_str(), "%*s %f", &val) == 1) {
            analyzerSetNoiseL(val);
            sendAnalyzerSnapshot("set_params");
            forceTel = true;
        }
    } else if (line.rfind("r-noise", 0) == 0 || line.rfind("noise-r", 0) == 0) {
        float val = 0.0f;
        if (sscanf(line.c_str(), "%*s %f", &val) == 1) {
            analyzerSetNoiseR(val);
            sendAnalyzerSnapshot("set_params");
            forceTel = true;
        }
    } else if (line.rfind("noise ", 0) == 0) {
        float val = 0.0f;
        if (sscanf(line.c_str(), "noise %f", &val) == 1) {
            analyzerSetNoiseL(val);
            analyzerSetNoiseR(val);
            sendAnalyzerSnapshot("set_params");
            forceTel = true;
        }
    } else if (equalsIgnoreCase(line.c_str(), "calibrate")) {
        analyzerCalibrateAdc();
        sendAnalyzerSnapshot("calibrated");
        forceTel = true;
    } else if (line.rfind("setchannel", 0) == 0 || line.rfind("chmode", 0) == 0) {
        int ch = 0;
        char modeStr[32] = {0};
        if (sscanf(line.c_str(), "%*s %31s", modeStr) == 1) {
            if (strcasecmp(modeStr, "left") == 0 || strcmp(modeStr, "1") == 0) ch = 1;
            else if (strcasecmp(modeStr, "right") == 0 || strcmp(modeStr, "2") == 0) ch = 2;
            else if (strcasecmp(modeStr, "mono") == 0 || strcmp(modeStr, "3") == 0) ch = 3;
            else ch = 0;
        }
        stateSetChannelMode(ch);
        uint8_t payload[2] = { 0, static_cast<uint8_t>(ch) };
        gaiaSendCommand(CMD_SET_TWS_AUDIO_ROUTING, payload, 2);
        forceTel = true;
        debugSerial.printf("OK: Channel mode set to %d (%s)\n", ch, getTwsChannelName(ch));
    } else if (equalsIgnoreCase(line.c_str(), "factory-reset") || equalsIgnoreCase(line.c_str(), "factory_reset") ||
               equalsIgnoreCase(line.c_str(), "nvs-reset") || equalsIgnoreCase(line.c_str(), "nvs_reset")) {
        debugSerial.println("Factory Reset: Erasing all NVS data to defaults and rebooting...");
        appPerformFactoryReset("FACTORY RESET (SHELL)", "uart");
    } else if (equalsIgnoreCase(line.c_str(), "alarm_stop") || equalsIgnoreCase(line.c_str(), "alarm-stop")) {
        powerSetAlarmsSilenced(true);
        forceTel = true;
    } else if (equalsIgnoreCase(line.c_str(), "tone-click") || equalsIgnoreCase(line.c_str(), "buzz-click")) {
        buzzerClick();
    } else if (equalsIgnoreCase(line.c_str(), "tone-test") || equalsIgnoreCase(line.c_str(), "buzz-test")) {
        static const BuzzStep testSeq[] = {
            {880, 90, BUZZER_DUTY_DEFAULT},
            {0, 40, 0},
            {1320, 90, BUZZER_DUTY_DEFAULT},
            {0, 40, 0},
            {1760, 140, BUZZER_DUTY_DEFAULT}
        };
        buzzerCustomSequence(testSeq, sizeof(testSeq) / sizeof(testSeq[0]));
    } else if (equalsIgnoreCase(line.c_str(), "scan")) {
        if (sensorsStartI2cScan()) debugSerial.println("Scanning I2C...");
        else sendAckErr("scan", "busy");
    } else if (equalsIgnoreCase(line.c_str(), "deviceinfo")) {
        handleCmdDeviceInfo(nullptr);
    } else if (equalsIgnoreCase(line.c_str(), "temp-scan") || line == "tempscan") {
        executeTempScan();
    } else if (line.rfind("temp-assign", 0) == 0) {
        char roleBuf[32] = "", romBuf[32] = "";
        sscanf(line.c_str(), "temp-assign %31s %31s", roleBuf, romBuf);
        executeTempAssign(roleBuf, romBuf);
    } else if (line.rfind("temp-swap", 0) == 0) {
        char r1[32] = "", r2[32] = "";
        sscanf(line.c_str(), "temp-swap %31s %31s", r1, r2);
        executeTempSwap(r1, r2);
    } else if (equalsIgnoreCase(line.c_str(), "setup") || equalsIgnoreCase(line.c_str(), "selftest")) {
        cJSON *b = cJSON_CreateBool(true);
        handleCmdSelftest(b);
        cJSON_Delete(b);
    } else {
        gaiaProcessConsoleCommand(line.c_str());
    }
}

void handleJsonLine(const std::string &line, uart_port_t srcPort) {
  stateTakeStorageError();
  if (stateIsRebootPending() || line.find('\0') != std::string::npos) return;

  cJSON *doc = cJSON_ParseWithOpts(line.c_str(), nullptr, true);
  if (!doc) return; // Invalid JSON / noise ignored

  ledRxPulse(); // Valid JSON packet received!

  cJSON *typeItem = cJSON_GetObjectItem(doc, "type");
  const char *type = (typeItem && cJSON_IsString(typeItem)) ? typeItem->valuestring : "";

  if (strcmp(type, "log") == 0 || strcmp(type, "commands_list") == 0) {
    char *out = cJSON_PrintUnformatted(doc);
    if (out) {
      debugSerial.println(out);
      free(out);
    }
    cJSON_Delete(doc);
    return;
  }

  if (strcmp(type, "get_commands") == 0 || strcmp(type, "get_command_list") == 0) {
    if (srcPort != UART_NUM_0) {
      cJSON_Delete(doc);
      return;
    }
    struct CommandHelpItem {
      const char *cmd;
      const char *desc;
    };
    struct CommandCategoryDef {
      const char *name;
      const char *desc;
      const CommandHelpItem *items;
      size_t count;
    };

    static const CommandHelpItem pwr_items[] = {
      {"pwr-on", "pwr-on [--bypass|-b] : Turn main power ON (optional runtime bypass)"},
      {"pwr-off", "pwr-off : Turn main power OFF (Standby mode)"},
      {"audio-on", "audio-on / audio-relay-on : Enable amplifier audio output relay"},
      {"audio-off", "audio-off / audio-relay-off : Disable amplifier audio output relay (Mute)"},
      {"spk-on", "spk-on : Enable speaker protector circuit & monitoring"},
      {"spk-off", "spk-off : Disable speaker protector circuit (bypass)"},
      {"sleep", "sleep <minutes> : Set auto power-off sleep timer"}
    };
    static const CommandHelpItem input_items[] = {
      {"bt-on", "bt-on : Enable Bluetooth audio input"},
      {"bt-off", "bt-off : Disable Bluetooth audio input (AUX fallback)"}
    };
    static const CommandHelpItem ana_items[] = {
      {"l-gain", "l-gain <val> : Set Left channel gain multiplier (real-time, temporary)"},
      {"r-gain", "r-gain <val> : Set Right channel gain multiplier (real-time, temporary)"},
      {"l-noise", "l-noise <val> : Set Left channel noise gate threshold (real-time, temporary)"},
      {"r-noise", "r-noise <val> : Set Right channel noise gate threshold (real-time, temporary)"},
      {"gain", "gain <val> : Set Left & Right channel gain multiplier"},
      {"noise", "noise <val> : Set Left & Right channel noise gate threshold"},
      {"ana-get", "ana-get : Query audio spectrum analyzer status"},
      {"ana-mode", "ana-mode <fft|vu> : Set spectrum analyzer visualization mode"},
      {"ana-bands", "ana-bands <8..64> : Set FFT bands count"},
      {"calibrate", "calibrate : Calibrate ADC zero-signal bias offset"}
    };
    static const CommandHelpItem fan_items[] = {
      {"fan-auto", "fan-auto : Enable automatic thermal fan control"},
      {"fan-custom", "fan-custom : Override thermal control with custom fan duty"},
      {"fan-duty", "fan-duty <0-1023> : Set custom fan PWM duty cycle"}
    };
    static const CommandHelpItem smps_items[] = {
      {"smps-on", "smps-on : Enable normal SMPS protection monitoring"},
      {"smps-cutoff", "smps-cutoff <volts> : Set SMPS low voltage cutoff threshold"}
    };
    static const CommandHelpItem tone_items[] = {
      {"tone", "tone -f <hz> -l <ms> -r <repeats> -d <delay> : Play buzzer tone (Linux beep syntax)"},
      {"tone-click", "tone-click : Play short UI click tone"},
      {"tone-test", "tone-test : Run pitch frequency audio test"}
    };
    static const CommandHelpItem gaia_items[] = {
      {"play", "play : Resume media playback"},
      {"pause", "pause : Pause media playback"},
      {"stop", "stop : Stop media playback"},
      {"mute", "mute : Mute or unmute Bluetooth AVRCP audio playback"},
      {"next", "next : Skip to next audio track"},
      {"prev", "prev : Return to previous audio track"},
      {"volup", "volup : Increase Bluetooth volume"},
      {"voldown", "voldown : Decrease Bluetooth volume"},
      {"battery", "battery : Query Bluetooth device battery level"},
      {"rssi", "rssi : Query Bluetooth link signal strength (RSSI)"},
      {"apiver", "apiver : Query GAIA protocol API version"},
      {"appver", "appver : Query QCC firmware application version"},
      {"reboot", "reboot : Soft reboot QCC Bluetooth module"},
      {"factoryreset", "factoryreset : Reset QCC module to factory defaults"},
      {"deletepdl", "deletepdl : Clear Bluetooth paired device list"},
      {"getbtname", "getbtname : Query Bluetooth broadcast name"},
      {"setbtname", "setbtname <name> : Set Bluetooth broadcast name"},
      {"getbtpin", "getbtpin : Query Bluetooth legacy PIN"},
      {"setbtpin", "setbtpin <pin> : Set Bluetooth legacy PIN"},
      {"getdevicename", "getdevicename : Query connected device name"},
      {"setdevicename", "setdevicename <name> : Set device name"},
      {"getbootmode", "getbootmode : Query QCC boot mode"},
      {"setbootmode", "setbootmode <mode> : Set QCC boot mode"},
      {"getmoduleid", "getmoduleid : Query QCC hardware module ID"},
      {"getpeeraddress", "getpeeraddress : Query TWS peer Bluetooth address"},
      {"getpreset", "getpreset : Query active hardware EQ preset index"},
      {"setpreset", "setpreset <0-6> : Select hardware EQ preset (0=Off, 1=Bass, etc.)"},
      {"getvolume", "getvolume : Query current QCC volume level"},
      {"changevolume", "changevolume <0-127> : Set absolute QCC volume level"},
      {"getbass", "getbass : Query Bass Boost feature status"},
      {"setbass", "setbass <0|1> : Enable or disable Bass Boost"},
      {"get3d", "get3d : Query 3D Audio Enhancement status"},
      {"set3d", "set3d <0|1> : Enable or disable 3D Audio Enhancement"},
      {"getusereq", "getusereq : Query User Parametric EQ state"},
      {"setusereq", "setusereq <0|1> : Enable or disable User Parametric EQ"},
      {"geteqparam", "geteqparam <bank> <param> : Query EQ parameter value"},
      {"seteqparam", "seteqparam <bank> <param> <val> : Set EQ parameter value"},
      {"playtone", "playtone <tone_id> : Trigger QCC internal ringtone ID"},
      {"getled", "getled : Query QCC LED control status"},
      {"setled", "setled <0|1> : Enable or disable QCC LED control"},
      {"regnotif", "regnotif <event_id> : Register for GAIA event notifications"},
      {"cancelnotif", "cancelnotif <event_id> : Cancel GAIA event notifications"},
      {"findremote", "findremote <0-2> : Set Find My Remote audio alert level"},
      {"gettwschan", "gettwschan <0|1> : Query TWS channel configuration"},
      {"settwschan", "settwschan <0|1> <0-3> : Set TWS channel configuration"},
      {"gettwsvol", "gettwsvol <0|1> : Query TWS peer volume"},
      {"settwsvol", "settwsvol <0|1> <0-127> : Set TWS peer volume"},
      {"getcodec", "getcodec : Query active Bluetooth audio codec"},
      {"setcodec", "setcodec <0-7> : Set active Bluetooth audio codec"},
      {"getpower", "getpower : Query QCC power state"},
      {"setpower", "setpower <0|1> : Set QCC power state"},
      {"getpio", "getpio : Query QCC PIO status"},
      {"setpio", "setpio <mask> <state> : Set QCC PIO output pins"},
      {"getaudiosrc", "getaudiosrc : Query active audio input source"},
      {"setaudiosrc", "setaudiosrc <0-5> : Set active audio input source"},
      {"enterpairing", "enterpairing : Force QCC Bluetooth into discoverable pairing mode"},
      {"getpromptlang", "getpromptlang : Query voice prompt language"},
      {"setpromptlang", "setpromptlang <id> : Set voice prompt language"},
      {"getspeech", "getspeech : Query speech recognition feature status"},
      {"setspeech", "setspeech <0|1> : Enable or disable speech recognition"},
      {"getdataendpoint", "getdataendpoint : Query data endpoint configuration"},
      {"setdataendpoint", "setdataendpoint <0|1> : Set data endpoint configuration"}
    };
    static const CommandHelpItem rtc_items[] = {
      {"rtc-sync", "rtc-sync : Synchronize DS3231 RTC hardware clock with host time"}
    };
    static const CommandHelpItem system_items[] = {
      {"setup", "setup : Run full amplifier hardware setup and self-diagnostics sequence"},
      {"deviceinfo", "deviceinfo : Display detailed MCU, sensor, and hardware status"},
      {"stats", "stats : Display runtime uptime, peak temperature, and fault history"},
      {"scan", "scan : Scan I2C bus for connected hardware devices"},
      {"reboot", "reboot : Perform software reboot of the amplifier ESP32 MCU"},
      {"factory-reset", "factory-reset : Factory reset (erase all NVS data to defaults and auto-reboot)"}
    };

    static const CommandCategoryDef amp_categories[] = {
      {"power", "Power & relay management", pwr_items, sizeof(pwr_items)/sizeof(pwr_items[0])},
      {"input", "Audio input routing & source selection", input_items, sizeof(input_items)/sizeof(input_items[0])},
      {"ana", "Audio spectrum analyzer calibration & settings", ana_items, sizeof(ana_items)/sizeof(ana_items[0])},
      {"fan", "Cooling fan & thermal management", fan_items, sizeof(fan_items)/sizeof(fan_items[0])},
      {"smps", "SMPS power supply protection & cutoff", smps_items, sizeof(smps_items)/sizeof(smps_items[0])},
      {"tone", "Buzzer tone & sound effects", tone_items, sizeof(tone_items)/sizeof(tone_items[0])},
      {"gaia_1", "QCC Bluetooth & GAIA protocol controls", gaia_items + 0, 14},
      {"gaia_2", "QCC Bluetooth & GAIA protocol controls", gaia_items + 14, 14},
      {"gaia_3", "QCC Bluetooth & GAIA protocol controls", gaia_items + 28, 14},
      {"gaia_4", "QCC Bluetooth & GAIA protocol controls", gaia_items + 42, 14},
      {"gaia_5", "QCC Bluetooth & GAIA protocol controls", gaia_items + 56, 6},
      {"rtc", "Real-time clock management", rtc_items, sizeof(rtc_items)/sizeof(rtc_items[0])},
      {"system", "MCU system configuration & diagnostic commands", system_items, sizeof(system_items)/sizeof(system_items[0])}
    };

    constexpr size_t total = sizeof(amp_categories)/sizeof(amp_categories[0]);
    for (size_t index = 0; index < total; ++index) {
      const auto& cat = amp_categories[index];
      cJSON* frame = cJSON_CreateObject();
      cJSON_AddStringToObject(frame, "ver", "1");
      cJSON_AddStringToObject(frame, "type", "commands_list");
      cJSON_AddStringToObject(frame, "origin", "AMPLIFIER");
      cJSON_AddNumberToObject(frame, "index", index);
      cJSON_AddNumberToObject(frame, "total", total);
      auto categories = cJSON_AddArrayToObject(frame, "categories");
      auto category = cJSON_CreateObject();
      cJSON_AddItemToArray(categories, category);
      cJSON_AddStringToObject(category, "name", cat.name);
      cJSON_AddStringToObject(category, "desc", cat.desc);
      auto items = cJSON_AddArrayToObject(category, "items");
      auto commands = cJSON_AddArrayToObject(frame, "commands");
      for (size_t i = 0; i < cat.count; ++i) {
        auto entry = cJSON_CreateObject();
        cJSON_AddItemToArray(items, entry);
        cJSON_AddStringToObject(entry, "cmd", cat.items[i].cmd);
        cJSON_AddStringToObject(entry, "desc", cat.items[i].desc);
        cJSON_AddItemToArray(commands, cJSON_CreateString(cat.items[i].cmd));
      }
      if (!index) {
        for (auto alias : {"audio-relay-on","audio-relay-off","spk-pwr-on","spk-pwr-off","beep","buzz","buzz-click","buzz-test","gain-l","gain-r","noise-l","noise-r"})
          cJSON_AddItemToArray(commands, cJSON_CreateString(alias));
      }
      char lineBuf[2047];
      if (cJSON_PrintPreallocated(frame, lineBuf, sizeof(lineBuf), false)) debugSerial.println(lineBuf);
      else sendAckErr("get_commands", "frame_size");
      cJSON_Delete(frame);
    }

    // 2. Forward get_commands request to Panel over UART2 (linkSerial) only if request didn't come from UART2
    if (srcPort != UART_NUM_2) {
      linkSerial.println("{\"type\":\"get_commands\"}");
    }

    cJSON_Delete(doc);
    return;
  }

  if (strcmp(type, "ping") == 0) {
    handleCmdPing(doc);
    cJSON_Delete(doc);
    return;
  }
  if (strcmp(type, "analyzer") == 0) {
    handleAnalyzerJson(doc);
    cJSON_Delete(doc);
    return;
  }
  if (strcmp(type, "cmd") != 0 && strcmp(type, "command") != 0) {
    cJSON_Delete(doc);
    return;
  }

  cJSON *cmd = cJSON_GetObjectItem(doc, "cmd");
  if (!cmd || !cJSON_IsObject(cmd)) {
    sendAckErr("cmd", "invalid");
    cJSON_Delete(doc);
    return;
  }

  cJSON *item = NULL;
  if ((item = cJSON_GetObjectItem(cmd, "power")) != NULL) {
    cJSON *bItem = cJSON_GetObjectItem(cmd, "bypass");
    if (!bItem) bItem = cJSON_GetObjectItem(cmd, "temp_bypass");
    handleCmdPower(item, bItem && cJSON_IsTrue(bItem));
  }
  if ((item = cJSON_GetObjectItem(cmd, "sleep_timer")) != NULL) handleCmdSleepTimer(item);
  if ((item = cJSON_GetObjectItem(cmd, "bt")) != NULL) handleCmdBt(item);
  if ((item = cJSON_GetObjectItem(cmd, "audio_relay")) != NULL) handleCmdAudioRelay(item);
  if ((item = cJSON_GetObjectItem(cmd, "audio_active")) != NULL) handleCmdAudioRelay(item);
  if ((item = cJSON_GetObjectItem(cmd, "display_text")) != NULL) handleCmdDisplayText(item);
  if ((item = cJSON_GetObjectItem(cmd, "spk_pwr")) != NULL) handleCmdSpkPwr(item);
  if ((item = cJSON_GetObjectItem(cmd, "spk")) != NULL) handleCmdSpkPwr(item);
  if ((item = cJSON_GetObjectItem(cmd, "smps_bypass")) != NULL) handleCmdSmpsBypass(item);
  if ((item = cJSON_GetObjectItem(cmd, "smps_cut")) != NULL) handleCmdSmpsCut(item);
  if ((item = cJSON_GetObjectItem(cmd, "smps_rec")) != NULL) handleCmdSmpsRec(item);
  if ((item = cJSON_GetObjectItem(cmd, "bt_off_min"))) {
    if (!cJSON_IsNumber(item) || item->valuedouble < 0 || item->valuedouble > 71582 ||
        item->valuedouble != item->valueint) sendAckErr("bt_off_min", "range");
    else {
      stateSetBtAutoOffMs(item->valueint * 60000UL);
      sendAckOkInt("bt_off_min", item->valueint, true);
    }
  }
  if ((item = cJSON_GetObjectItem(cmd, "bt_autooff")) != NULL) handleCmdBtAutoOff(item);
  if ((item = cJSON_GetObjectItem(cmd, "auto_sense_en")) != NULL) handleCmdAutoSenseEn(item);
  if ((item = cJSON_GetObjectItem(cmd, "auto_sense_timeout")) != NULL) handleCmdAutoSenseTimeout(item);
  if ((item = cJSON_GetObjectItem(cmd, "auto_sense_thresh")) != NULL) handleCmdAutoSenseThresh(item);
  if ((item = cJSON_GetObjectItem(cmd, "tune")) != NULL) handleCmdTune(item);
  if ((item = cJSON_GetObjectItem(cmd, "media")) != NULL) handleCmdMedia(item);
  if ((item = cJSON_GetObjectItem(cmd, "fan_mode")) != NULL) handleCmdFanMode(item);
  if ((item = cJSON_GetObjectItem(cmd, "fan_duty")) != NULL) handleCmdFanDuty(item);
  if ((item = cJSON_GetObjectItem(cmd, "rtc_set_epoch")) != NULL) handleCmdRtcSetEpoch(item);
  if ((item = cJSON_GetObjectItem(cmd, "tone")) != NULL) handleCmdTone(item);
  if ((item = cJSON_GetObjectItem(cmd, "buzz")) != NULL) handleCmdTone(item);
  if ((item = cJSON_GetObjectItem(cmd, "buzz_enabled")) != NULL) {
    if (cJSON_IsBool(item)) {
      buzzSetEnabled(cJSON_IsTrue(item));
      sendAckOkBool("buzz_enabled", cJSON_IsTrue(item), true);
      forceTel = true;
    }
  }
  if ((item = cJSON_GetObjectItem(cmd, "buzz_volume")) != NULL) {
    if (cJSON_IsNumber(item)) {
      int vol = std::clamp((int)std::lround(item->valuedouble), 0, 100);
      buzzerSetVolume((uint8_t)vol);
      sendAckOkInt("buzz_volume", vol, true);
      forceTel = true;
    }
  }
  if ((item = cJSON_GetObjectItem(cmd, "nvs_reset")) != NULL) handleCmdFactoryReset(item);
  if ((item = cJSON_GetObjectItem(cmd, "factory_reset")) != NULL) handleCmdFactoryReset(item);
  if ((item = cJSON_GetObjectItem(cmd, "mcu_reboot")) != NULL) {
    if (cJSON_IsTrue(item)) {
      sendAckOkBool("mcu_reboot", true, true);
      stateRequestReboot(100);
    }
  }
  if ((item = cJSON_GetObjectItem(cmd, "alarm_stop")) != NULL) handleCmdAlarmStop(item);
  if ((item = cJSON_GetObjectItem(cmd, "btn_lock")) != NULL) handleCmdBtnLock(item);
  if ((item = cJSON_GetObjectItem(cmd, "bt_continue")) != NULL) handleCmdBtContinue(item);
  if ((item = cJSON_GetObjectItem(cmd, "stats")) != NULL) handleCmdGetStats(item);
  if ((item = cJSON_GetObjectItem(cmd, "ping")) != NULL) handleCmdPing(item);
  if ((item = cJSON_GetObjectItem(cmd, "deviceinfo")) != NULL) handleCmdDeviceInfo(item);
  if ((item = cJSON_GetObjectItem(cmd, "temp_scan")) != NULL) { if (cJSON_IsTrue(item)) executeTempScan(); }
  if ((item = cJSON_GetObjectItem(cmd, "temp_assign")) != NULL) {
      cJSON *rItem = cJSON_GetObjectItem(item, "role");
      cJSON *mItem = cJSON_GetObjectItem(item, "rom");
      if (!cJSON_IsString(rItem) || !cJSON_IsString(mItem)) sendAckErr("temp_assign", "invalid");
      else {
          executeTempAssign(rItem->valuestring, mItem->valuestring);
      }
  }
  if ((item = cJSON_GetObjectItem(cmd, "temp_swap")) != NULL) {
      cJSON *r1Item = cJSON_GetObjectItem(item, "role1");
      cJSON *r2Item = cJSON_GetObjectItem(item, "role2");
      if (!cJSON_IsString(r1Item) || !cJSON_IsString(r2Item)) sendAckErr("temp_swap", "invalid");
      else {
          executeTempSwap(r1Item->valuestring, r2Item->valuestring);
      }
  }
  if ((item = cJSON_GetObjectItem(cmd, "setup")) != NULL) handleCmdSelftest(item);
  if ((item = cJSON_GetObjectItem(cmd, "selftest")) != NULL) handleCmdSelftest(item);

  if ((item = cJSON_GetObjectItem(cmd, "play")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendAvrcpControl(AVRCP_PLAY); }
  if ((item = cJSON_GetObjectItem(cmd, "pause")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendAvrcpControl(AVRCP_PAUSE); }
  if ((item = cJSON_GetObjectItem(cmd, "stop")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendAvrcpControl(AVRCP_STOP); }
  if ((item = cJSON_GetObjectItem(cmd, "next")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendAvrcpControl(AVRCP_FORWARD); }
  if ((item = cJSON_GetObjectItem(cmd, "prev")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendAvrcpControl(AVRCP_BACKWARD); }
  if ((item = cJSON_GetObjectItem(cmd, "volup")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendAvrcpControl(AVRCP_VOLUME_UP); }
  if ((item = cJSON_GetObjectItem(cmd, "voldown")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendAvrcpControl(AVRCP_VOLUME_DOWN); }
  if ((item = cJSON_GetObjectItem(cmd, "getpreset")) != NULL) { gaiaSendCommand(CMD_GET_EQ_CONTROL); }
  if ((item = cJSON_GetObjectItem(cmd, "setpreset")) != NULL) { uint8_t p = (uint8_t)item->valuedouble; stateSetEqPreset(p); gaiaSendCommand(CMD_SET_EQ_CONTROL, &p, 1); forceTel = true; }
  if ((item = cJSON_GetObjectItem(cmd, "getvolume")) != NULL) { gaiaSendCommand(CMD_GET_VOLUME); }
  if ((item = cJSON_GetObjectItem(cmd, "changevolume")) != NULL) { uint8_t vol = (uint8_t)item->valuedouble; gaiaSendCommand(CMD_CHANGE_VOLUME, &vol, 1); }
  if ((item = cJSON_GetObjectItem(cmd, "enterpairing")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_ENTER_BLUETOOTH_PAIRING_MODE); }
  if ((item = cJSON_GetObjectItem(cmd, "battery")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_CURRENT_BATTERY_LEVEL); }
  if ((item = cJSON_GetObjectItem(cmd, "rssi")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_CURRENT_RSSI); }
  if ((item = cJSON_GetObjectItem(cmd, "apiver")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_API_VERSION); }
  if ((item = cJSON_GetObjectItem(cmd, "appver")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_APPLICATION_VERSION); }
  if ((item = cJSON_GetObjectItem(cmd, "reboot")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_DEVICE_RESET); }
  if ((item = cJSON_GetObjectItem(cmd, "qcc_reboot")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_DEVICE_RESET); }
  if ((item = cJSON_GetObjectItem(cmd, "factoryreset")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_FACTORY_DEFAULT_RESET); }
  if ((item = cJSON_GetObjectItem(cmd, "deletepdl")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_DELETE_PDL); }
  if ((item = cJSON_GetObjectItem(cmd, "getbtname")) != NULL) { if (cJSON_IsTrue(item)) { uint8_t payload[2] = {0x00, 0xC8}; gaiaSendCommand(CMD_RETRIEVE_PS_KEY, payload, 2); } }
  if ((item = cJSON_GetObjectItem(cmd, "getbtpin")) != NULL) { if (cJSON_IsTrue(item)) { uint8_t payload[2] = {0x00, 0xFA}; gaiaSendCommand(CMD_RETRIEVE_PS_KEY, payload, 2); } }
  if ((item = cJSON_GetObjectItem(cmd, "getbass")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_BASS_BOOST_CONTROL); }
  if ((item = cJSON_GetObjectItem(cmd, "setbass")) != NULL) { uint8_t b = (uint8_t)item->valuedouble; stateSetBassBoost(b != 0); gaiaSendCommand(CMD_SET_BASS_BOOST_CONTROL, &b, 1); forceTel = true; }
  if ((item = cJSON_GetObjectItem(cmd, "get3d")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_3D_ENHANCEMENT_CONTROL); }
  if ((item = cJSON_GetObjectItem(cmd, "set3d")) != NULL) { uint8_t b = (uint8_t)item->valuedouble; stateSet3dAudio(b != 0); gaiaSendCommand(CMD_SET_3D_ENHANCEMENT_CONTROL, &b, 1); forceTel = true; }
  if ((item = cJSON_GetObjectItem(cmd, "getchannel")) != NULL) { if (cJSON_IsTrue(item)) { uint8_t payload[1] = {0}; gaiaSendCommand(CMD_GET_TWS_AUDIO_ROUTING, payload, 1); } }
  if ((item = cJSON_GetObjectItem(cmd, "setchannel")) != NULL) {
    uint8_t ch = (uint8_t)item->valuedouble;
    if (ch > 3) ch = 0;
    stateSetChannelMode(ch);
    uint8_t payload[2] = { 0, ch };
    gaiaSendCommand(CMD_SET_TWS_AUDIO_ROUTING, payload, 2);
    forceTel = true;
  }
  if ((item = cJSON_GetObjectItem(cmd, "getusereq")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_USER_EQ_CONTROL); }
  if ((item = cJSON_GetObjectItem(cmd, "setusereq")) != NULL) { uint8_t u = (uint8_t)item->valuedouble; gaiaSendCommand(CMD_SET_USER_EQ_CONTROL, &u, 1); }
  if ((item = cJSON_GetObjectItem(cmd, "getdevicename")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_DEVICE_NAME); }
  if ((item = cJSON_GetObjectItem(cmd, "getbootmode")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_BOOT_MODE); }
  if ((item = cJSON_GetObjectItem(cmd, "getmoduleid")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_MODULE_ID); }
  if ((item = cJSON_GetObjectItem(cmd, "getpeeraddress")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_PEER_ADDRESS); }
  if ((item = cJSON_GetObjectItem(cmd, "getcodec")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_CODEC); }
  if ((item = cJSON_GetObjectItem(cmd, "setcodec")) != NULL) { uint8_t c = (uint8_t)item->valuedouble; gaiaSendCommand(CMD_SET_CODEC, &c, 1); }
  if ((item = cJSON_GetObjectItem(cmd, "getpower")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_POWER_STATE); }
  if ((item = cJSON_GetObjectItem(cmd, "setpower")) != NULL) {
    uint8_t p = (uint8_t)item->valuedouble;
    if (p == 0) {
      if (gaiaIsConnected()) gaiaSendCommand(CMD_SET_POWER_STATE, &p, 1);
      powerSetBtEnabled(false);
    } else {
      powerSetBtEnabled(true);
      if (gaiaIsConnected()) gaiaSendCommand(CMD_SET_POWER_STATE, &p, 1);
    }
  }
  if ((item = cJSON_GetObjectItem(cmd, "getpio")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_PIO_STATE); }
  if ((item = cJSON_GetObjectItem(cmd, "getaudiosrc")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_AUDIO_SOURCE); }
  if ((item = cJSON_GetObjectItem(cmd, "setaudiosrc")) != NULL) { uint8_t a = (uint8_t)item->valuedouble; gaiaSendCommand(CMD_SET_AUDIO_SOURCE, &a, 1); }
  if ((item = cJSON_GetObjectItem(cmd, "getpromptlang")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_AUDIO_PROMPT_LANGUAGE); }
  if ((item = cJSON_GetObjectItem(cmd, "setpromptlang")) != NULL) { uint8_t l = (uint8_t)item->valuedouble; gaiaSendCommand(CMD_CHANGE_AUDIO_PROMPT_LANGUAGE, &l, 1); }
  if ((item = cJSON_GetObjectItem(cmd, "getspeech")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_SPEECH_RECOGNITION_CONTROL); }
  if ((item = cJSON_GetObjectItem(cmd, "setspeech")) != NULL) { uint8_t s = (uint8_t)item->valuedouble; gaiaSendCommand(CMD_SET_SPEECH_RECOGNITION_CONTROL, &s, 1); }
  if ((item = cJSON_GetObjectItem(cmd, "getdataendpoint")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_DATA_ENDPOINT_MODE); }
  if ((item = cJSON_GetObjectItem(cmd, "setdataendpoint")) != NULL) { uint8_t d = (uint8_t)item->valuedouble; gaiaSendCommand(CMD_SET_DATA_ENDPOINT_MODE, &d, 1); }
  if ((item = cJSON_GetObjectItem(cmd, "getled")) != NULL) { if (cJSON_IsTrue(item)) gaiaSendCommand(CMD_GET_LED_CONTROL); }
  if ((item = cJSON_GetObjectItem(cmd, "setled")) != NULL) { uint8_t l = (uint8_t)item->valuedouble; gaiaSendCommand(CMD_SET_LED_CONTROL, &l, 1); }
  if ((item = cJSON_GetObjectItem(cmd, "gaia")) != NULL && cJSON_IsString(item)) { gaiaProcessConsoleCommand(item->valuestring); }

  cJSON_Delete(doc);
}

void commsHandlersTick() {
    TempSensorScanResult result;
    if (sensorsTakeTempScan(result)) sendTempScanResult(result);
}
