package com.park.animal.common.config

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoMoreInteractions

class FlywayConfigTest {
    @Test
    fun startupOnlyMigratesWithoutRepairingChecksumDrift() {
        val flyway = mock<Flyway>()
        FlywayConfig().migrateStrategy().migrate(flyway)
        verify(flyway).migrate()
        verifyNoMoreInteractions(flyway)
    }
}
