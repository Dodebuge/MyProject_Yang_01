# Docker + k3s(k3d) 배포·모니터링

Spring 서버(`spring-app`)를 컨테이너로 만들어 k3d 클러스터에 올리고 Prometheus·Grafana로 봅니다.

## 안전 규칙

- **실제 주문은 꺼진 채로 시작합니다.** 새 PVC의 `trader.db`는 자동매매 설정이 모두 `enabled: false`입니다. 실험이 끝나기 전에는 화면에서 켜지 않습니다.
- **`replicas: 1` + `strategy: Recreate`**: 롤링 업데이트는 잠깐 파드 2개가 함께 떠서 같은 신호로 주문이 두 번 나갈 수 있습니다. Recreate는 기존 파드를 먼저 끄고 새 파드를 띄웁니다 (그동안 잠깐 중단).
- **키는 Secret으로만** 넣습니다. `.env`는 `.dockerignore`로 이미지에서 빠지고, Git·ConfigMap에도 넣지 않습니다.

## 1. 이미지 (저장소 루트에서)

```bash
docker build -f spring-app/Dockerfile -t trader:0.1 .
docker run --rm -p 8080:8080 -e KB_OPENAPI_APP_KEY=xxx -e KB_OPENAPI_APP_SECRET=xxx trader:0.1
curl localhost:8080/actuator/health/readiness     # {"status":"UP"}
```

1단계 JDK 21로 Gradle 빌드, 2단계 JRE 21에 푼 jar + CDS 아카이브(`app.jsa`)만 둡니다. `--build-arg CDS=0`이면 CDS 없이.

## 2. 클러스터

```bash
k3d cluster create trader --agents 1
k3d image import trader:0.1 -c trader
kubectl create namespace trader
kubectl -n trader create secret generic broker-keys \
  --from-literal=KB_OPENAPI_APP_KEY=xxx --from-literal=KB_OPENAPI_APP_SECRET=xxx
  # 토스를 쓰면 --from-literal=TOSS_OPENAPI_CLIENT_ID=... --from-literal=TOSS_OPENAPI_CLIENT_SECRET=...
kubectl -n trader apply -f k8s/trader.yaml
kubectl -n trader port-forward svc/trader 8080:8080      # http://localhost:8080
```

새 이미지 배포: 태그를 올려 `k3d image import` 뒤 `kubectl -n trader set image deploy/trader trader=trader:0.2`.

## 3. 모니터링

```bash
helm repo add prometheus-community https://prometheus-community.github.io/helm-charts
helm repo update
helm install mon prometheus-community/kube-prometheus-stack -n monitoring --create-namespace
kubectl -n trader apply -f k8s/servicemonitor.yaml
kubectl -n monitoring port-forward svc/mon-grafana 3000:80   # admin / kubectl -n monitoring get secret mon-grafana -o jsonpath='{.data.admin-password}' | base64 -d
```

대시보드 패널 (PromQL):

| 패널 | 쿼리 |
|---|---|
| JVM 힙 | `sum(jvm_memory_used_bytes{namespace="trader",area="heap"})` |
| GC 시간 | `rate(jvm_gc_pause_seconds_sum{namespace="trader"}[5m])` |
| HTTP p95 | `histogram_quantile(0.95, sum by (le, uri) (rate(http_server_requests_seconds_bucket{namespace="trader"}[5m])))` |
| 재시작 | `kube_pod_container_status_restarts_total{namespace="trader"}` |
| 증권사 API p95 | `histogram_quantile(0.95, sum by (le, broker) (rate(trader_broker_call_seconds_bucket{namespace="trader"}[5m])))` |
| 증권사 API 오류율 | `sum by (broker) (rate(trader_broker_call_seconds_count{result="error"}[5m])) / sum by (broker) (rate(trader_broker_call_seconds_count[5m]))` |
| 마지막 성공 뒤 경과 | `max by (broker) (trader_broker_last_ok_age_seconds)` |
| 주문 결과 | `sum by (side, result, resend) (increase(trader_order_total[1h]))` |

서비스 메트릭 (`spring-app/.../BrokerMetrics.java`):

- `trader.broker.call{broker=kb|toss, result=ok|error}`: 증권사 API 호출 한 번(KB TR, 토스 조회·주문)의 시간. 시세만이 아니라 모든 호출입니다.
- `trader.broker.last.ok.age{broker}`: 마지막 성공 뒤 지난 초 (시세가 끊겼는지).
- `trader.order{side, result=accepted|rejected|no_response, resend}`: 주문. `resend=true`는 응답을 못 받아 **같은 멱등 키**로 다시 보낸 주문이라 두 번 체결되지 않습니다.

## readiness

`/actuator/health/readiness` = Spring 기본 상태 + `quoteCache`(시세 캐시 `Monitor`의 첫 적재 시도가 끝났는가). 성공이 아니라 **끝남** 기준이라 휴장일·KB 장애·키 오류에도 Ready가 됩니다 (키가 틀려도 약 50초). liveness에는 넣지 않아 적재가 늦어도 재시작되지 않습니다. Jetson `deploy.sh`도 이 주소로 배포 성공을 판정합니다.

## 4. 실험 결과

| 실험 | 방법 | 결과 |
|---|---|---|
| 준비된 파드만 트래픽 | readiness를 시세 캐시 적재 뒤에만 UP으로 하고 재배포 | 준비 전 요청 _건 |
| 메모리 한도 | `limits.memory`를 낮춰 OOMKilled → 재시작 관찰 | 재시작까지 _초, 대시보드 신호: _ |
| 기동 시간 | `trader:0.1` vs `--build-arg CDS=0` 이미지의 파드 Ready 시간 | CDS 켬 _초 / 끔 _초 |

Ready 시간: `kubectl -n trader get pod -l app=trader -o jsonpath='{.items[0].status.conditions}'`의 `PodScheduled`→`Ready` 시각 차이.
