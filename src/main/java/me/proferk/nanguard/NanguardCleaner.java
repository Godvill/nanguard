package me.proferk.nanguard;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

import java.util.ArrayList;
import java.util.List;

public final class NanguardCleaner {

	private NanguardCleaner() {}

	/** Полный прогон: битое здоровье — добить, остальное — почистить. Возвращает [killed, cleaned]. */
	public static int[] process(LivingEntity entity, boolean apply) {
		int killed = 0;
		int cleaned = 0;

		if (NaNGuard.isBad(entity.getHealth())) {
			if (apply) entity.kill();
			killed++;
		}

		cleaned = cleanSoft(entity, apply);
		return new int[] { killed, cleaned };
	}

	/** Мягкая чистка: absorption и битые модификаторы атрибутов. Возвращает число почистенных значений. */
	public static int cleanSoft(LivingEntity entity, boolean apply) {
		int cleaned = 0;
		String name = entity.getName().getString();

		float absorption = entity.getAbsorptionAmount();
		if (NaNGuard.isBad(absorption)) {
			if (apply) entity.setAbsorptionAmount(0.0F);
			NanguardLog.block("absorption", name, absorption, 0.0F);
			cleaned++;
		}

		for (AttributeInstance inst : entity.getAttributes().getSyncableAttributes()) {
			if (!NaNGuard.isBad(inst.getValue())) continue;

			List<AttributeModifier> toRemove = new ArrayList<>();
			for (AttributeModifier m : inst.getModifiers()) {
				if (NaNGuard.isBad(m.getAmount())) toRemove.add(m);
			}
			if (apply && !toRemove.isEmpty()) {
				for (AttributeModifier m : toRemove) inst.removeModifier(m);
			}

			NanguardLog.block("attribute", name, (float) inst.getValue(), 0.0F);
			cleaned++;
		}

		return cleaned;
	}

	/** Хук на загрузку сущности из сохранения: чистим мягко, битое здоровье — только лог. */
	public static void cleanOnLoad(Entity entity) {
		if (!(entity instanceof LivingEntity living)) return;

		// Свежая загрузка = новая жизнь для watch-состояния: дрейф и кулдаун с нуля.
		NanguardWatch.reset(living.getUUID());

		if (NaNGuard.isBad(living.getHealth())) {
			NanguardLog.block("health-on-load", living.getName().getString(), living.getHealth(), 0.0F);
		}
		cleanSoft(living, true);
	}
}
