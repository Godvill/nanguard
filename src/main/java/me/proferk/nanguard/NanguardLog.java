package me.proferk.nanguard;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class NanguardLog {
  private static final Logger LOGGER = LoggerFactory.getLogger("nanguard");
  private static final String OWN_PKG = "me.proferk.nanguard";

  private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();
  private static final Map<String, Integer> COUNTS = new ConcurrentHashMap<>();

  private static final int WATCH_INTERVAL_TICKS = 20;
  private static final int WATCH_MAX_TRACKED = 4096;
  // Порог «аномального масштаба» в единицах здоровья (HP): 100 000 HP = 50 000 сердец за один удар.
  // Честные бои в сборке дают максимум сотни HP, так что срабатывание = почти наверняка баг формулы.
  private static final float NEG_EXTREME_THRESHOLD = 100_000F;
  private static final Map<UUID, Long> WATCH_LAST_TICK = new ConcurrentHashMap<>();

  public static void block(String what, String entityName, float bad, float fixed) {
      String caller = callerClass();
      int n = COUNTS.merge(what + "|" + caller, 1, Integer::sum);
      if (SEEN.add(what + "|" + caller)) {
          LOGGER.warn("[nanguard] Blocked {} = {} on {} -> {} (call #{})\nStack ([MOD?] = чужой код, вероятно источник):{}",
                  what, bad, entityName, fixed, n, filteredStack());
      } else if (n % 10 == 0) {
          LOGGER.warn("[nanguard] Blocked {} = {} on {} -> {} (call #{}, caller: {})\nStack #{}:{}",
                  what, bad, entityName, fixed, n, caller, n, filteredStack());
      } else {
          LOGGER.info("[nanguard] Blocked {} = {} on {} -> {} (call #{}, caller: {})",
                  what, bad, entityName, fixed, n, caller);
      }
  }

  /**
   * Наблюдение за absorption.
   *
   * Логика [NEG]:
   *  - "почтовый ящик" (0.0 -> -урон, гаснет между событиями) — МОЛЧИТ: это хак модов, безвредный;
   *  - [NEG-STUCK]  — минус ЗАДЕРЖАЛСЯ (old < 0 и current < 0): усиленный урон, лог + автосброс;
   *  - [NEG-EXTREME] — разовое значение за порогом NEG_EXTREME_THRESHOLD: лог без сброса.
   *
   * @return true, если вызывающий mixin должен сбросить absorption в 0 (застрявший минус)
   */
public static boolean watch(String entityName, UUID entityId, long gameTime,
                            float old, float current) {
    boolean bad = NaNGuard.isBad(current);
    boolean negative = current < 0.0F;
    boolean persistent = negative && old < 0.0F;
    boolean extreme = negative && Math.abs(current) > NEG_EXTREME_THRESHOLD;
    boolean shouldClear = persistent;

    if (WATCH_LAST_TICK.size() > WATCH_MAX_TRACKED) {
        WATCH_LAST_TICK.clear();
    }

    if (bad || persistent || extreme) {
        Long last = WATCH_LAST_TICK.get(entityId);
        boolean throttled = last != null && gameTime - last < WATCH_INTERVAL_TICKS;
        WATCH_LAST_TICK.put(entityId, gameTime);
        if (throttled) return shouldClear;

        String mark = bad ? " [BAD]" : persistent ? " [NEG-STUCK]" : " [NEG-EXTREME]";
        LOGGER.info("[nanguard][watch]{} {} absorption: {} -> {}{}",
                mark, entityName, old, current, shortStack());
        return shouldClear;
    }

    // Безвредный «почтовый ящик» (0.0 -> -урон) — ПОЛНАЯ тишина: не логируем,
    // не трогаем троттлинг обычных значений, просто выходим.
    if (negative) return false;

    // Обычные положительные значения — прежний ритм: не чаще раза в 20 тиков.
    Long last = WATCH_LAST_TICK.get(entityId);
    if (last != null && gameTime - last < WATCH_INTERVAL_TICKS) return false;

    WATCH_LAST_TICK.put(entityId, gameTime);
    LOGGER.info("[nanguard][watch] {} absorption: {} -> {}{}",
            entityName, old, current, shortStack());
    return false;
}


  public static void clearWatchCache() {
      WATCH_LAST_TICK.clear();
  }

    private static String shortStack() {
      StringBuilder sb = new StringBuilder();
      StackTraceElement[] st = Thread.currentThread().getStackTrace();
      for (int i = 2, found = 0; i < st.length && found < 6; i++) {
          String cls = st[i].getClassName();
          String method = st[i].getMethodName();
          if (cls.startsWith("me.proferk.nanguard")) continue;
          if (method.contains("handler$") || method.contains("nanguard$")) continue; // свои кадры миксина
          boolean mod = !(cls.startsWith("net.minecraft") || cls.startsWith("com.mojang"));
          sb.append(mod ? " | [MOD?] " : " | ").append(st[i]);
          found++;
      }
      return sb.toString();
  }

  private static String callerClass() {
      String fallback = "unknown";
      for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
          String cls = f.getClassName();
          if (skip(cls)) continue;
          if (cls.startsWith("net.minecraft") || cls.startsWith("com.mojang")) {
              if (fallback.equals("unknown")) fallback = cls;
              continue;
          }
          return cls;
      }
      return fallback;
  }

  private static String filteredStack() {
      StringBuilder sb = new StringBuilder();
      int shown = 0;
      for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
          String cls = f.getClassName();
          if (skip(cls)) continue;
          if (++shown > 20) { sb.append("\n  ..."); break; }
          boolean fromMod = !cls.startsWith("net.minecraft") && !cls.startsWith("com.mojang");
          sb.append("\n  ").append(fromMod ? "[MOD?] " : "       ").append(f);
      }
      if (shown == 0) sb.append("\n  (весь стек — только vanilla, см. RAW)");
      sb.append("\nRAW (первые 15 кадров):");
      StackTraceElement[] st = Thread.currentThread().getStackTrace();
      for (int i = 0; i < Math.min(15, st.length); i++) sb.append("\n  at ").append(st[i]);
      return sb.toString();
  }

  private static boolean skip(String cls) {
      return cls.startsWith("java.") || cls.startsWith("jdk.") || cls.startsWith("sun.")
              || cls.startsWith("org.spongepowered") || cls.startsWith("com.llamalad7")
              || cls.startsWith("net.fabricmc") || cls.contains(".mixin.")
              || cls.startsWith(OWN_PKG);
  }

  private NanguardLog() {}
}
