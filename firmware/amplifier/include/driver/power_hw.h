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
uint32_t powerHwGetBtLastLowMs();
void powerHwResetBtLastLowMs();
void powerHwSetFanDuty(uint16_t duty);
uint16_t powerHwGetFanDuty();

bool powerHwReadSmpsFault();
bool powerHwReadSpkProtect();
