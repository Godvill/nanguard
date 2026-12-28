package me.proferk.nanguard;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;

import net.minecraft.resources.ResourceLocation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class NaNGuard implements ModInitializer {
	public static final String MOD_ID = "nanguard";
	public static final float LIMIT = 1_000_000.0F;

	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		// Конфиг watch-режима читаем первым: до команд, событий и сущностей.
		NanguardWatch.load();

		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
				NanguardCommand.register(dispatcher));

		ServerEntityEvents.ENTITY_LOAD.register((entity, level) ->
				NanguardCleaner.cleanOnLoad(entity));

		LOGGER.info("[nanguard] initialized");
	}

	public static boolean isBad(float v) {
		return Float.isNaN(v) || Float.isInfinite(v) || Math.abs(v) > LIMIT;
	}

	public static boolean isBad(double v) {
		return Double.isNaN(v) || Double.isInfinite(v) || Math.abs(v) > LIMIT;
	}

	public static ResourceLocation id(String path) {
		return new ResourceLocation(MOD_ID, path);
	}
}
