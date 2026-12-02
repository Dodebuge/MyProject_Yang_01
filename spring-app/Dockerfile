# 컨테이너 이미지 (k8s/README.md). 화면 HTML·docs를 저장소 루트에서 가져오므로 빌드 컨텍스트는 저장소 루트:
#   docker build -f spring-app/Dockerfile -t trader:0.1 .
#   docker build -f spring-app/Dockerfile --build-arg CDS=0 -t trader:0.1-nocds .   # 기동 시간 비교용
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN cd spring-app && chmod +x gradlew && ./gradlew :bootJar --no-daemon

FROM eclipse-temurin:21-jre
ARG CDS=1
WORKDIR /app
COPY --from=build /src/spring-app/build/libs/kb-openapi-spring.jar /tmp/app.jar
# run.sh와 같은 방식: jar를 풀고 한 번 띄웠다 끝내며(onRefresh) CDS 아카이브를 만듦. 실패해도 CDS 없이 실행
RUN java -Djarmode=tools -jar /tmp/app.jar extract --destination /app && rm /tmp/app.jar \
 && if [ "$CDS" = "1" ]; then \
      mkdir -p /tmp/cds && KB_DATA_DIR=/tmp/cds KB_OPENAPI_APP_KEY=cds KB_OPENAPI_APP_SECRET=cds java -XX:ArchiveClassesAtExit=/app/app.jsa \
        -Dspring.context.exit=onRefresh -Dserver.port=0 -jar /app/kb-openapi-spring.jar > /tmp/cds.log 2>&1 \
      || echo "CDS 학습 실패, CDS 없이 실행"; rm -rf /tmp/cds; \
    fi \
 && useradd -r -u 10001 app && mkdir -p /data && chown app /data
USER 10001
ENV KB_DATA_DIR=/data TZ=Asia/Seoul
EXPOSE 8080
# app.jsa가 없으면 -Xshare:auto가 조용히 CDS 없이 시작
ENTRYPOINT ["sh", "-c", "exec java -XX:SharedArchiveFile=/app/app.jsa -Xshare:auto -XX:TieredStopAtLevel=1 $JAVA_OPTS -jar /app/kb-openapi-spring.jar"]
