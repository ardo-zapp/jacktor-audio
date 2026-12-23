package com.jacktor.audiopanel.service

import com.jacktor.audiopanel.repository.AmplifierRepository

/**
 * Shared runtime container so Android MainActivity and PanelOverlayService
 * observe the exact same telemetry repository, connection manager, and flash poller.
 */
class PanelSharedRuntime(
    val repository: AmplifierRepository,
    val connMgr: TelemetryConnectionManager,
    val statusFetcher: StatusFetcher
)
