package kb.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MonitorTest {

    /** readiness: 첫 refresh가 끝나기 전 OUT_OF_SERVICE, 끝나면 KB가 전부 실패해도 UP (휴장일·장애에도 Ready) */
    @Test
    void healthUpAfterFirstRefreshEvenIfAllFail() throws Exception {
        Path dir = Files.createTempDirectory("monitor");
        Chart chart = new Chart(null, dir.resolve("recent_searches.txt"));
        Monitor monitor = new Monitor(chart, new MonitorQuotes(Sqlite.jdbc(dir.resolve("kb.db"))),
                (m, c, x) -> { throw new IOException("KB 끊김"); },
                (tr, body) -> { throw new IOException("KB 끊김"); });
        QuoteCacheHealth health = new QuoteCacheHealth(monitor);
        assertEquals("OUT_OF_SERVICE", health.health().getStatus().getCode());
        monitor.refreshQuietly();
        assertEquals("UP", health.health().getStatus().getCode());
    }

    /** 저장·실패 기록·빠진 종목 삭제 (monitor.py 자체 점검과 같은 경우). */
    @Test
    @SuppressWarnings("unchecked")
    void refreshSavesQuotesToDb() throws Exception {
        Path dir = Files.createTempDirectory("monitor");
        Chart chart = new Chart(null, dir.resolve("recent_searches.txt"));
        chart.saveMonitorItems("{\"items\": [{\"market\": \"us\", \"code\": \"NVDA\", \"exchange\": \"NAS\"}]}");
        Monitor monitor = new Monitor(chart, new MonitorQuotes(Sqlite.jdbc(dir.resolve("kb.db"))), (m, c, x) -> {
            assertTrue(!"SPY".equals(c) || "AMX".equals(x));
            if ("QQQ".equals(c)) {
                throw new IOException("조회 실패");
            }
            List<Map<String, Object>> cs = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                Map<String, Object> k = new LinkedHashMap<>();
                k.put("d", String.format("2026%04d", i));
                k.put("c", (double) i);
                k.put("o", 0.0);
                cs.add(k);
            }
            return Map.of("candles", cs);
        }, (tr, body) -> {  // 금리·원유 TR
            if ("IVSA0070".equals(tr)) {
                return Map.of("out4", List.of(Map.of("symbl_cd", "CME@ES", "now_prc", "7700"),
                        Map.of("symbl_cd", "NYM@CL", "now_prc", " 101.41", "up_dwn_r_p2", "  3.51", "dt_tm", "20261016")));
            }
            throw new IOException("KB 끊김");  // IVA10370 실패: 국고채 칸만 오류
        });

        Map<String, Object> q = (Map<String, Object>) monitor.refresh().get("quotes");
        Set<String> want = new HashSet<>();
        List<Map<String, Object>> fixed = new ArrayList<>(Monitor.INDICES);
        fixed.addAll(Monitor.BONDS);
        for (Map<String, Object> ix : fixed) {
            want.add(ix.get("market") + ":" + ix.get("code"));
        }
        want.add("us:NVDA");
        want.addAll(List.of("macro:wti", "macro:kr5y", "macro:kr10y"));
        assertEquals(want, q.keySet());
        Map<String, Object> wti = (Map<String, Object>) q.get("macro:wti");
        assertEquals(101.41, wti.get("value"));
        assertEquals(3.51, wti.get("change"));
        assertEquals("20261016", wti.get("date"));
        assertEquals("KB 끊김", ((Map<String, Object>) q.get("macro:kr10y")).get("error"));
        Map<String, Object> qqq = (Map<String, Object>) q.get("us:QQQ");
        assertEquals("조회 실패", qqq.get("error"));
        assertFalse(qqq.containsKey("candles"));
        List<Map<String, Object>> spy = (List<Map<String, Object>>) ((Map<String, Object>) q.get("us:SPY")).get("candles");
        assertEquals(Monitor.KEEP_CANDLES, spy.size());
        assertEquals(Map.of("d", "20260049", "c", 49.0), spy.get(spy.size() - 1));  // 날짜·종가만 남김

        chart.saveMonitorItems("{\"items\": []}");
        assertFalse(((Map<String, Object>) monitor.refresh().get("quotes")).containsKey("us:NVDA"));  // 목록에서 뺀 종목은 지움
        assertEquals(Monitor.INDICES, monitor.listing().get("indices"));
        assertEquals(Monitor.BONDS, monitor.listing().get("bonds"));
        assertEquals(List.of(), monitor.listing().get("items"));
    }
}
