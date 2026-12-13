package com.engine.engine_server.worker;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HeartbeatServiceConfigTest {
    @Test
    void validatesHeartbeatAndLeaseSeconds() {
        assertThatThrownBy(() -> new HeartbeatService(null, 5, 10))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("heartbeat=");

        assertThatCode(() -> new HeartbeatService(null, 4, 10))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> new HeartbeatService(null, 0, 10))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new HeartbeatService(null, 10, 0))
                .isInstanceOf(IllegalStateException.class);
    }
}
