package me.proferk.nanguard;

import net.minecraft.world.entity.LivingEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class NanguardLog {
  private static final Logger LOGGER = LoggerFactory.getLogger("nanguard");
  private static final String OWN_PKG = "me.proferk.nanguard";

  private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();
  private static final Map<String, Integer> COUNTS = new ConcurrentHashMap<>();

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

  /** Сброс дедупликации block() — вызывается из /nanguard reload. */
public static void clearSeenCache() {
    SEEN.clear();
    COUNTS.clear();
}
public static String safeName(LivingEntity entity) {
    try {
        return entity.getName().getString();
    } catch (Throwable t) {
        try {
            return entity.getType().toShortString();
        } catch (Throwable t2) {
            return entity.getClass().getSimpleName();
        }
    }
}

  /** Доступ к логгеру для остальных классов (например, NanguardWatch при чтении конфига). */
  public static org.slf4j.Logger logger() { return LOGGER; }

  /**
   * WARN о накопленном залпе (дрейф за порогом).
   * kind = "absorption" / "health"; mark = null или "NEG-EXTREME".
   * Глубина стека берётся из конфига nanguard-watch.json (stackDepth).
   */
  public static void jump(String kind, LivingEntity entity,
                      float old, float neu, float drift, String mark) {

    try {
        LOGGER.warn("[nanguard][jump]{} {} {}: {} -> {} (drift {})\nStack:{}",
                mark == null ? "" : " [" + mark + "]",
                safeName(entity), kind, old, neu, drift,
                stackFrames(NanguardWatch.config().stackDepth));
    } catch (Throwable t) {
        LOGGER.warn("[nanguard][jump] logging failed: {}", t.toString());
    }
}

  private static String stackFrames(int depth) {
      StringBuilder sb = new StringBuilder();
      StackTraceElement[] st = Thread.currentThread().getStackTrace();
      for (int i = 2, found = 0; i < st.length && found < depth; i++) {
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
