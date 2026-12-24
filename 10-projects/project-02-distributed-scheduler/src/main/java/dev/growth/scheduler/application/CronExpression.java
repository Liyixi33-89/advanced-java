package dev.growth.scheduler.application;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.BitSet;

/**
 * 轻量 Cron 解析（不引入 Quartz 依赖）：
 * - 支持 6 段：秒 分 时 日 月 周；也支持 5 段：分 时 日 月 周（秒固定 0）；
 * - 每段支持 `*`、`n`、`a-b`、`a,b,c`、`*&#47;n`、`a-b/n`；
 * - 周：0 或 7 = 周日，1 = 周一 … 6 = 周六；
 * - 日与周同时受限时按 AND 处理（与 Quartz 的 OR 语义不同，文档已注明）。
 */
public final class CronExpression {
    private final BitSet seconds = new BitSet(60);
    private final BitSet minutes = new BitSet(60);
    private final BitSet hours = new BitSet(24);
    private final BitSet daysOfMonth = new BitSet(32);
    private final BitSet months = new BitSet(13);
    private final BitSet daysOfWeek = new BitSet(7);
    private final String text;

    private CronExpression(String text) {
        this.text = text;
        String[] parts = text == null ? new String[0] : text.trim().split("\\s+");
        if (parts.length != 5 && parts.length != 6) {
            throw new IllegalArgumentException("cron 需要 5 或 6 段: " + text);
        }
        String sec = parts.length == 6 ? parts[0] : "0";
        String min = parts.length == 6 ? parts[1] : parts[0];
        String hour = parts.length == 6 ? parts[2] : parts[1];
        String dom = parts.length == 6 ? parts[3] : parts[2];
        String mon = parts.length == 6 ? parts[4] : parts[3];
        String dow = parts.length == 6 ? parts[5] : parts[4];
        parse(sec, seconds, 0, 59, "秒");
        parse(min, minutes, 0, 59, "分");
        parse(hour, hours, 0, 23, "时");
        parse(dom, daysOfMonth, 1, 31, "日");
        parse(mon, months, 1, 12, "月");
        parse(dow, daysOfWeek, 0, 6, "周");
        if (seconds.isEmpty() || minutes.isEmpty() || hours.isEmpty() || daysOfMonth.isEmpty()
                || months.isEmpty() || daysOfWeek.isEmpty()) {
            throw new IllegalArgumentException("cron 存在空字段: " + text);
        }
    }

    public static CronExpression parse(String text) {
        return new CronExpression(text);
    }

    public String text() {
        return text;
    }

    /** 下一个触发时间（严格晚于 from）；找不到（如 2 月 31 日）返回 null。 */
    public LocalDateTime nextAfter(LocalDateTime from) {
        LocalDateTime candidate = from.plusSeconds(1).withNano(0);
        LocalDateTime limit = from.plusDays(366);
        while (candidate.isBefore(limit)) {
            if (!months.get(candidate.getMonthValue())) {
                candidate = candidate.plusMonths(1).withDayOfMonth(1).withHour(0).withMinute(0).withSecond(0);
                continue;
            }
            if (!dayMatches(candidate)) {
                candidate = candidate.plusDays(1).withHour(0).withMinute(0).withSecond(0);
                continue;
            }
            if (!hours.get(candidate.getHour())) {
                candidate = candidate.plusHours(1).withMinute(0).withSecond(0);
                continue;
            }
            if (!minutes.get(candidate.getMinute())) {
                candidate = candidate.plusMinutes(1).withSecond(0);
                continue;
            }
            if (!seconds.get(candidate.getSecond())) {
                candidate = candidate.plusSeconds(1);
                continue;
            }
            return candidate;
        }
        return null;
    }

    /** 是否正好命中（秒级匹配）。 */
    public boolean matches(LocalDateTime time) {
        return seconds.get(time.getSecond())
                && minutes.get(time.getMinute())
                && hours.get(time.getHour())
                && dayMatches(time)
                && months.get(time.getMonthValue());
    }

    private boolean dayMatches(LocalDateTime time) {
        int dom = time.getDayOfMonth();
        int cronDow = time.getDayOfWeek().getValue() % 7;
        return daysOfMonth.get(dom) && daysOfWeek.get(cronDow);
    }

    private static void parse(String field, BitSet target, int min, int max, String label) {
        for (String part : field.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                throw new IllegalArgumentException(label + " 字段为空: " + field);
            }
            // Quartz 风格 '?' 等价于 '*'（日/周字段常用）
            if ("?".equals(token)) {
                token = "*";
            }
            int step = 1;
            String range = token;
            int slash = token.indexOf('/');
            if (slash >= 0) {
                range = token.substring(0, slash);
                step = Integer.parseInt(token.substring(slash + 1));
                if (step <= 0) {
                    throw new IllegalArgumentException(label + " 步长必须为正: " + token);
                }
            }
            int start;
            int end;
            if ("*".equals(range)) {
                start = min;
                end = max;
            } else if (range.contains("-")) {
                String[] bounds = range.split("-", 2);
                start = Integer.parseInt(bounds[0]);
                end = Integer.parseInt(bounds[1]);
            } else {
                start = Integer.parseInt(range);
                end = slash >= 0 ? max : start;
            }
            // 周的 7 归一为 0（周日）
            if (label.equals("周")) {
                if (start == 7) {
                    start = 0;
                }
                if (end == 7) {
                    end = 6;
                }
            }
            if (start < min || end > max || start > end) {
                throw new IllegalArgumentException(label + " 超出范围 [" + min + "," + max + "]: " + token);
            }
            for (int v = start; v <= end; v += step) {
                target.set(v);
            }
        }
    }

    /** 简单封装：nextAfter 的秒级时间（便于测试断言）。 */
    public LocalDateTime nextAfter(String from) {
        return nextAfter(LocalDateTime.parse(from));
    }

    /** 当前时区下 now 之后的下一分钟触发时间（只关心秒为 0 的表达式）。 */
    public LocalDateTime nextAfterNow(ZoneId zone) {
        return nextAfter(LocalDateTime.now(zone));
    }
}