package kb.app;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * readiness 헬스 "quoteCache" (application.properties의 readiness 그룹, liveness에는 없음):
 * 시작 뒤 시세 캐시(Monitor) 첫 적재 시도가 끝나야 UP → k8s readinessProbe·Jetson deploy.sh가 그때부터 트래픽을 보냄.
 * Monitor에 직접 구현하지 않는 이유: 인터페이스가 생기면 @Async 프록시가 JDK 프록시가 되어 시작이 실패함.
 */
@Component("quoteCache")
class QuoteCacheHealth implements HealthIndicator {

    private final Monitor monitor;

    QuoteCacheHealth(Monitor monitor) {
        this.monitor = monitor;
    }

    @Override
    public Health health() {
        return monitor.loaded() ? Health.up().build()
                : Health.outOfService().withDetail("reason", "시세 캐시 적재 전").build();
    }
}
