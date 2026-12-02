package kb.app;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Timer;

/**
 * 증권사 API·주문 메트릭 (/actuator/prometheus, k8s/README.md 3장). KBClient·TossClient는 Bean이 아니라서
 * Spring Boot가 Prometheus 레지스트리를 붙여 두는 Metrics.globalRegistry에 바로 기록합니다 (단위 테스트에서는 기록 없음).
 */
final class BrokerMetrics {

    interface Call<T> {
        T run() throws IOException;
    }

    private static final Map<String, AtomicLong> LAST_OK = new ConcurrentHashMap<>();

    private BrokerMetrics() {
    }

    /** trader.broker.call{broker, result=ok|error} 시간, 성공하면 trader.broker.last.ok.age{broker} 기준 시각 갱신 */
    static <T> T call(String broker, Call<T> call) throws IOException {
        Timer.Sample sample = Timer.start();
        String result = "error";
        try {
            T out = call.run();
            result = "ok";
            lastOk(broker).set(System.currentTimeMillis());
            return out;
        } finally {
            sample.stop(Timer.builder("trader.broker.call").publishPercentileHistogram()
                    .tags("broker", broker, "result", result).register(Metrics.globalRegistry));
        }
    }

    /** 주문 결과: accepted(접수) | rejected(증권사 거절) | no_response(응답 못 받음, 같은 키로 다시 보냄). resend: 같은 멱등 키로 다시 보낸 주문 */
    static void order(String side, boolean resend, String result) {
        Metrics.counter("trader.order", "side", side, "resend", String.valueOf(resend), "result", result).increment();
    }

    /** 마지막 성공 뒤 지난 초. 아직 성공이 없으면 NaN */
    private static AtomicLong lastOk(String broker) {
        return LAST_OK.computeIfAbsent(broker, b -> {
            AtomicLong t = new AtomicLong();
            Gauge.builder("trader.broker.last.ok.age", t, x -> x.get() == 0 ? Double.NaN : (System.currentTimeMillis() - x.get()) / 1000.0)
                    .baseUnit("seconds").tag("broker", b).register(Metrics.globalRegistry);
            return t;
        });
    }
}
