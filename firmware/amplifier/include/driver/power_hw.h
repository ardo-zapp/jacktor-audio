#pragma once
#include <cstdint>

void powerHwInit();
void powerHwTick();
bool powerHwSmpsOn();
uint32_t powerHwSmpsOnSince();
bool powerHwSpeakerOn();
uint32_t powerHwSpeakerOnSince();
void powerHwSetRelaySmps(bool on);
void powerHwSetRelayAudio(bool on);
void powerHwSetSpeakerPins(bool powerOn);
void powerHwSetBtPins(bool enable);
bool powerHwReadBtStatus();
bool powerHwReadBtReady();
struct BtEdge { uint32_t ms; bool on; };
bool powerHwPopEdge(BtEdge& edge);
void powerHwResetEdges();
void powerHwSetFanDuty(uint16_t duty);
uint16_t powerHwGetFanDuty();

bool powerHwReadSmpsFault();
int powerHwReadSmpsFaultRaw();
bool powerHwReadSpkProtect();
