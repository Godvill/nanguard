package me.proferk.nanguard; // пакет как у тебя в миксине

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

public final class NanguardCommand {
    private static final Logger LOGGER = LoggerFactory.getLogger("nanguard");
    private static final float LIMIT = 1_000_000.0F;

    private static final Attribute[] WATCHED = {
            Attributes.MAX_HEALTH, Attributes.ARMOR, Attributes.ARMOR_TOUGHNESS,
            Attributes.MOVEMENT_SPEED, Attributes.ATTACK_DAMAGE, Attributes.ATTACK_SPEED,
            Attributes.ATTACK_KNOCKBACK, Attributes.KNOCKBACK_RESISTANCE,
            Attributes.FOLLOW_RANGE, Attributes.FLYING_SPEED, Attributes.LUCK
    };

    private NanguardCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("nanguard")
        .requires(source -> source.hasPermission(2))
        .executes(ctx -> run(ctx.getSource(), false))   // голый /nanguard = scan
        .then(Commands.literal("scan")
                .executes(ctx -> run(ctx.getSource(), false)))
        .then(Commands.literal("fix")
                .executes(ctx -> run(ctx.getSource(), true)))
        .then(Commands.literal("fixme")
                .executes(ctx -> fixMe(ctx.getSource()))));

    }

    private static boolean isBad(float v) {
        return Float.isNaN(v) || Float.isInfinite(v) || Math.abs(v) > LIMIT;
    }

    private static boolean isBad(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) || Math.abs(v) > LIMIT;
    }

    private static int run(CommandSourceStack source, boolean apply) {
        int scanned = 0;
        int killed = 0;
        int cleaned = 0;

        for (ServerLevel level : source.getServer().getAllLevels()) {
            int levelKilled = 0;
            int levelCleaned = 0;
            for (var entity : level.getAllEntities()) {
                if (!(entity instanceof LivingEntity living)) continue;
                if (living.isRemoved()) continue;
                scanned++;
                int[] res = process(living, apply);
                levelKilled += res[0];
                levelCleaned += res[1];
            }
            if (levelKilled > 0 || levelCleaned > 0) {
                LOGGER.info("[nanguard] {}: killed {}, cleaned {}",
                        level.dimension().location(), levelKilled, levelCleaned);
            }
            killed += levelKilled;
            cleaned += levelCleaned;
        }

        String result = "[nanguard] " + (apply ? "Done" : "Dry run") + ": scanned " + scanned
        + ", would kill " + killed + ", would clean " + cleaned;
source.sendSuccess(() -> Component.literal(result), false);


        return killed;
    }

    // res[0] — убито, res[1] — вычищено
    private static int[] process(LivingEntity living, boolean apply) {
        String name = living.getName().getString();
        boolean isPlayer = living instanceof ServerPlayer;

        AttributeInstance maxAttr = living.getAttribute(Attributes.MAX_HEALTH);
        double max = maxAttr == null ? 20.0 : maxAttr.getValue();
        float hp = living.getHealth();

        // Битое здоровье или битый max_health -> смерть с дропом
        if (isBad(hp) || isBad(max)) {
            if (apply) {
                // Важно: NaN не проходит проверку health <= 0, поэтому сначала
                // нормализуем здоровье, а потом добиваем штатным kill().
                // health = 1.0 — не битое значение, миксин его пропускает как есть.
                living.setHealth(1.0F);
                living.kill(); // hurt(genericKill, MAX) -> die() -> лут и опыт
                LOGGER.info("[nanguard] kill{}: {} health={} max={}",
                        isPlayer ? "-player" : "", name, hp, max);
            } else {
                LOGGER.info("[nanguard] scan{}: {} would be killed (health={} max={})",
                        isPlayer ? "-player" : "", name, hp, max);
            }
            return new int[]{1, 0};
        }

        if (living.isDeadOrDying()) return new int[]{0, 0};

        int cleaned = 0;

        float ab = living.getAbsorptionAmount();
        if (isBad(ab)) {
            cleaned++;
            if (apply) {
                living.setAbsorptionAmount(0.0F);
                LOGGER.info("[nanguard] clean: {} absorption {} -> 0.0", name, ab);
            } else {
                LOGGER.info("[nanguard] scan: {} absorption {} (bad)", name, ab);
            }
        }

        cleaned += cleanBadModifiers(living, apply);
        return new int[]{0, cleaned};
    }

    private static int cleanBadModifiers(LivingEntity living, boolean apply) {
        int cleaned = 0;
        String name = living.getName().getString();
        for (Attribute attr : WATCHED) {
            AttributeInstance inst = living.getAttribute(attr);
            if (inst == null) continue;
            for (AttributeModifier mod : new ArrayList<>(inst.getModifiers())) {
                if (!isBad(mod.getAmount())) continue;
                cleaned++;
                if (apply) {
                    inst.removeModifier(mod);
                    LOGGER.info("[nanguard] clean: {} {} removed bad modifier {} (amount={})",
                            name, attr.getDescriptionId(), mod.getId(), mod.getAmount());
                } else {
                    LOGGER.info("[nanguard] scan: {} {} bad modifier {} (amount={})",
                            name, attr.getDescriptionId(), mod.getId(), mod.getAmount());
                }
            }
        }
        return cleaned;
    }

    private static int fixMe(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Only for players"));
            return 0;
        }
        int[] res = process(player, true);
        source.sendSuccess(() -> Component.literal(
        "[nanguard] On you: killed " + res[0] + ", cleaned " + res[1]), false);

        return res[0] + res[1];
    }
}
