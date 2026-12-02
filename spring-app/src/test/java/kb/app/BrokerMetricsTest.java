package kb.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class BrokerMetricsTest {

    @Test
    void recordsCallsAndOrders() throws Exception {
        SimpleMeterRegistry reg = new SimpleMeterRegistry();
        Metrics.addRegistry(reg);
        try {
            assertEquals("x", BrokerMetrics.call("test", () -> "x"));
            assertThrows(IOException.class, () -> BrokerMetrics.call("test", () -> { throw new IOException("끊김"); }));
            assertEquals(1, reg.get("trader.broker.call").tags("broker", "test", "result", "ok").timer().count());
            assertEquals(1, reg.get("trader.broker.call").tags("broker", "test", "result", "error").timer().count());
            double age = reg.get("trader.broker.last.ok.age").tags("broker", "test").gauge().value();
            assertTrue(age >= 0 && age < 5, "age " + age);

            BrokerMetrics.order("BUY", false, "accepted");
            BrokerMetrics.order("BUY", true, "accepted");
            assertEquals(1, reg.get("trader.order").tags("side", "BUY", "resend", "true", "result", "accepted").counter().count());
        } finally {
            Metrics.removeRegistry(reg);
        }
    }
}
