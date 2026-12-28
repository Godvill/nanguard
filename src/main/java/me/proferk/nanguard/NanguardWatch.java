package me.proferk.nanguard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.entity.LivingEntity;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Watch-режим: логируем только аномалии, штатные сеты — тишина.
 *
 * Логика зеркалит «отрицательную сторону» из NanguardLog:
 *  - сет из конструктора сущности (спавн) — стартовое здоровье, тишина;
 *  - сет при загрузке из NBT (чанки, перезаход) — тишина, grace стартует заново;
 *  - первые spawnGraceTicks тиков жизни сущности — молчание: фаза начальной
 *    настройки статов модами (левеллеры и т.п.) не считается залпом;
 *  - одноразовый сет (0 -> X) — как «почтовый ящик»: тишина, это легитимный бафф;
 *  - усиление уже ненулевого значения (5 -> 10 -> 20...) — копим ДРЕЙФ,
 *    пока он не пересечёт порог: WARN со стеком виновника;
 *  - порог ЗАЛПА относительный (доля от max_health) с минимальным абсолютным
 *    полом — одинаково работает и на ванильных 20 HP, и на боссах в тысячи HP;
 *  - смена направления (рост -> падение/урон/стирание) — дрейф сбрасывается,
 *    поэтому осцилляции «бафф/дебафф» порога никогда не наберут;
 *  - рост, размазанный по времени (реген, пассивные баффы), не считается залпом.
 *
 * Наблюдение не имеет права ронять игру: любые исключения (полу-созданные NPC,
 * null-профили и т.п.) гасятся и логируются строкой-предупреждением.
 */
public final class NanguardWatch {

    public static final class Config {
        /** Доля от max_health, которую абсорбция должна набрать за окно, чтобы считаться залпом. */
        public float absorptionRelJump = 0.5F;
        /** Минимальный абсолютный дрейф абсорбции — отсекает шум мелких сущностей. */
        public float absorptionMinAbsJump = 4.0F;
        /** Доля от max_health, которую здоровье должно набрать за окно, чтобы считаться залпом. */
        public float healthRelJump = 0.5F;
        /** Минимальный абсолютный дрейф здоровья — отсекает шум регенерации и лечения. */
        public float healthMinAbsJump = 5.0F;
        /** Если изменения дальше этого окна (в тиках) — это плавный рост, не залп. */
        public int driftWindowTicks = 20;
        /** Период молчания после первой встречи сущности (в тиках): фаза спавна и
         *  начальной настройки статов модами не считается залпом. */
        public int spawnGraceTicks = 100;
        /** Кулдаун лога на сущность (в тиках). */
        public int logCooldownTicks = 100;
        /** Кадров стека виновника в WARN. */
        public int stackDepth = 8;
        /** Запасной клапан: пакеты, чьи залпы не логируем (счётчик дрейфа сбрасывается). */
        public String[] trustedPackages = new String[0];
    }

    private static final float NEG_EXTREME_THRESHOLD = 100_000F;
    private static final int MAX_TRACKED = 4096;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile Config config = new Config();

    private static final class State {
        float drift;
        long lastChange;
        long lastLog;
        long born = -1L;
    }

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();

    private NanguardWatch() {}

    public static Config config() { return config; }

    public static void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("nanguard-watch.json");
        try {
            if (Files.exists(file)) {
                try (Reader r = Files.newBufferedReader(file)) {
                    Config read = GSON.fromJson(r, Config.class);
                    if (read != null) { sanitize(read); config = read; }
                }
            } else {
                try (Writer w = Files.newBufferedWriter(file)) {
                    GSON.toJson(config, w);
                }
            }
            NanguardLog.logger().info("[nanguard] watch config: healthRelJump={}, healthMinAbs={}, absorptionRelJump={}, absorptionMinAbs={}, grace={}, window={}, cooldown={}",
                    config.healthRelJump, config.healthMinAbsJump,
                    config.absorptionRelJump, config.absorptionMinAbsJump,
                    config.spawnGraceTicks, config.driftWindowTicks, config.logCooldownTicks);
        } catch (Exception ex) {
            NanguardLog.logger().warn("[nanguard] watch config not loaded, defaults in effect: {}", ex.toString());
        }
    }

    /** Gson создаёт объект в обход конструктора: отсутствующие в JSON поля
     *  читаются как 0.0 — возвращаем им дефолты из кода. */
    private static void sanitize(Config c) {
        if (c.absorptionRelJump <= 0 || c.absorptionRelJump > 10) c.absorptionRelJump = 0.5F;
        if (c.absorptionMinAbsJump <= 0) c.absorptionMinAbsJump = 4.0F;
        if (c.healthRelJump <= 0 || c.healthRelJump > 10) c.healthRelJump = 0.5F;
        if (c.healthMinAbsJump <= 0) c.healthMinAbsJump = 5.0F;
        if (c.driftWindowTicks <= 0) c.driftWindowTicks = 20;
        if (c.spawnGraceTicks < 0) c.spawnGraceTicks = 100;
        if (c.logCooldownTicks < 0) c.logCooldownTicks = 100;
        if (c.stackDepth <= 0) c.stackDepth = 8;
    }

    /**
     * Наблюдение за absorption. Возвращает true, если mixin должен отменить запись
     * и сбросить absorption в 0 (только [NEG-STUCK], как раньше).
     */
    public static boolean observeAbsorption(LivingEntity entity, float old, float neu) {
        try {
            return observeAbsorptionInner(entity, old, neu);
        } catch (Throwable t) {
            // Watch не роняет игру: сущность может быть в полу-созданном состоянии.
            NanguardLog.logger().warn("[nanguard] watch absorption failed: {}", t.toString());
            return false;
        }
    }

    private static boolean observeAbsorptionInner(LivingEntity entity, float old, float neu) {
        if (entity.level() == null || entity.level().isClientSide) return false;
        if (NaNGuard.isBad(old) || NaNGuard.isBad(neu)) return false; // блокирующий handler уже отработал

        boolean negative = neu < 0.0F;

        // «Почтовый ящик» (0.0 -> -урон) — тишина; разовый запредельный минус — лог без сброса.
        if (negative && old >= 0.0F) {
            if (Math.abs(neu) > NEG_EXTREME_THRESHOLD) {
                NanguardLog.jump("absorption", entity, old, neu, 0.0F, "NEG-EXTREME");
            }
            return false;
        }

        // [NEG-STUCK] — минус задержался: автосброс в 0, прежний контракт.
        if (negative) {
            NanguardLog.block("absorption-stuck-reset", NanguardLog.safeName(entity), neu, 0.0F);
            return true;
        }

        observeDrift(entity, old, neu, config().absorptionRelJump, config().absorptionMinAbsJump, "absorption");
        return false;
    }

    /** Наблюдение за health. Автофикса нет — только WARN на аномальный залп. */
    public static void observeHealth(LivingEntity entity, float old, float neu) {
        try {
            if (entity.level() == null || entity.level().isClientSide) return;
            if (NaNGuard.isBad(old) || NaNGuard.isBad(neu)) return; // блокирующий handler уже отработал
            observeDrift(entity, old, neu, config().healthRelJump, config().healthMinAbsJump, "health");
        } catch (Throwable t) {
            NanguardLog.logger().warn("[nanguard] watch health failed: {}", t.toString());
        }
    }

    private static void observeDrift(LivingEntity entity, float old, float neu,
                                     float relJump, float minAbs, String kind) {
        if (entity.level() == null) return;
        if (isEntityInit()) {
            STATES.remove(entity.getUUID()); // спавн/загрузка чанка — grace начнётся заново
            return;
        }

        long now = entity.level().getGameTime();

        // Накопление — только усиление уже ненулевого значения (аналог «-5, потом -10»).
        // Одноразовый сет (0 -> X), урон и стирание — тишина, накопление сбрасывается.
        if (!(old > 0.0F && neu > old)) {
            State st = STATES.get(entity.getUUID());
            if (st != null) { st.drift = 0.0F; st.lastChange = 0L; }
            return;
        }

        if (STATES.size() > MAX_TRACKED) STATES.clear();

        State st = STATES.computeIfAbsent(entity.getUUID(), k -> new State());

        // Первая встреча: фиксируем момент рождения (grace отсчитывается от него).
        if (st.born == -1L) st.born = now;

        // Grace-период: фаза начальной настройки статов модами — молчание.
        if (now - st.born < config().spawnGraceTicks) {
            st.drift = 0.0F;
            st.lastChange = now;
            return;
        }

        // Рост размазан по времени (реген, пассивные баффы) — не залп: сброс.
        if (now - st.lastChange > config().driftWindowTicks) st.drift = 0.0F;
        st.lastChange = now;

        // Кулдаун лога: после свежего WARN копим дальше, но не спамим.
        if (now - st.lastLog < config().logCooldownTicks) {
            st.drift += neu - old;
            return;
        }

        float drift = st.drift + (neu - old);
        st.drift = drift;

        // Залп засчитан, только если он:
        //   1) велик ОТНОСИТЕЛЬНО максимума сущности (доля от max_health);
        //   2) прошёл минимальный абсолютный пол — отсекает шум регенерации.
        float max = entity.getMaxHealth();
        boolean over = drift >= minAbs && (max > 0.0F && drift / max >= relJump);
        if (!over) return;

        st.lastLog = now;
        st.drift = 0.0F;

        if (isTrustedCaller()) return; // запасной клапан

        NanguardLog.jump(kind, entity, old, neu, drift, null);
    }

    /**
     * Сет health/absorption при создании или загрузке сущности — не залп, игнорируем.
     * method_5749 = readAdditionalSaveData, method_5651 = Entity.load (intermediary, 1.20.1).
     */
    private static boolean isEntityInit() {
        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
            String cls = f.getClassName();
            if (cls.startsWith("me.proferk.nanguard")) continue;
            if (cls.startsWith("net.minecraft") || cls.startsWith("com.mojang")) {
                String m = f.getMethodName();
                if (m.equals("<init>") || m.equals("method_5749") || m.equals("method_5651")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isTrustedCaller() {
        String[] trusted = config().trustedPackages;
        if (trusted.length == 0) return false;
        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
            for (String p : trusted) {
                if (f.getClassName().startsWith(p)) return true;
            }
        }
        return false;
    }

    /** Сброс состояния (ENTITY_LOAD, reload). */
    public static void reset(UUID id) { STATES.remove(id); }

    public static void clearState() { STATES.clear(); }
}
