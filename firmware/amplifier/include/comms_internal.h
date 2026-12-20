#pragma once
#include <cstdint>
#include <cstddef>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <string>
#include <cJSON.h>
#include "state.h"

#include "driver/uart.h"
#include "freertos/FreeRTOS.h"
#include "freertos/semphr.h"

bool takeUartTxMutex(TickType_t xTicksToWait = portMAX_DELAY);
void giveUartTxMutex();

class EspIdfUart {
private:
  uart_port_t _port;
public:
  EspIdfUart(uart_port_t port) : _port(port) {}
  void println(const char* s) {
    if (!takeUartTxMutex()) return;
    if (s && *s) uart_write_bytes(_port, s, strlen(s));
    uart_write_bytes(_port, "\n", 1);
    giveUartTxMutex();
  }
  void println(const std::string& s) { println(s.c_str()); }
  void printf(const char* format, ...) {
    char buf[256];
    va_list args;
    va_start(args, format);
    vsnprintf(buf, sizeof(buf), format, args);
    va_end(args);
    buf[strcspn(buf, "\r\n")] = 0;
    println(buf);
  }
};

extern EspIdfUart linkSerial;
extern EspIdfUart debugSerial;
extern uint32_t lastRxBlink;
extern uint32_t lastTxBlink;
extern uint32_t rxOverflows;
extern bool otaReady;
extern bool forceTel;

void ledRxPulse();
void sendTelemetry(cJSON *root);
void sendDebugLogJson(cJSON *root);
void sendDebugLog(const char *msg);

bool equalsIgnoreCase(const char *a, const char *b);
const char *fanModeToStr(FanMode m);
bool fanModeFromStr(const char *s, FanMode &out);

void sendAckOkBool(const char *key, bool val, bool tone);
void sendAckOkInt(const char *key, int val, bool tone);
void sendAckOkFloat(const char *key, float val, bool tone);
void sendAckOkStr(const char *key, const char *val, bool tone);

void sendAckErr(const char *key, const char *reason);

void sendLogInfoOffset(int32_t offset);
void sendLogErrorReason(const char *msg, const char *reason);
