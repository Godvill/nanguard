package me.proferk.nanguard.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import me.proferk.nanguard.NanguardLog;
import me.proferk.nanguard.NanguardWatch;

@Mixin(LivingEntity.class)
public class LivingEntityMixin {

  private static final Logger LOGGER = LoggerFactory.getLogger("nanguard");

  private static final float NANGUARD_LIMIT = 1_000_000.0F;

  private static final ThreadLocal<Boolean> NANGUARD_REENTRY = ThreadLocal.withInitial(() -> Boolean.FALSE);
  private static final ThreadLocal<Boolean> NANGUARD_KILL = ThreadLocal.withInitial(() -> Boolean.FALSE);

  @Inject(method = "hurt", at = @At("HEAD"))
  private void nanguard$onHurtHead(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
      NANGUARD_KILL.set("genericKill".equals(source.getMsgId()));
  }

  @Inject(method = "hurt", at = @At("RETURN"))
  private void nanguard$onHurtReturn(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
      NANGUARD_KILL.set(false);
  }

  @Inject(method = "heal", at = @At("HEAD"), cancellable = true)
  private void nanguard$fixHealIn(float amount, CallbackInfo ci) {
      LivingEntity self = (LivingEntity) (Object) this;
      if (NANGUARD_REENTRY.get()) return;

      if (nanguard$isBad(amount)) {
          NanguardLog.block("heal-in", self.getName().getString(), amount, 0.0F);
          ci.cancel();
      }
  }

  @ModifyReturnValue(method = "getDamageAfterArmorAbsorb", at = @At("RETURN"))
  private float nanguard$fixArmorStage(float original, DamageSource source, float amount) {
      // Честный /kill пропускаем целиком
      if (NANGUARD_KILL.get()) return original;
      if (!nanguard$isBad(original)) return original;
      NanguardLog.block("armor-stage", ((LivingEntity) (Object) this).getName().getString(), original, 0.0F);
      return 0.0F;
  }

  @ModifyReturnValue(method = "getDamageAfterMagicAbsorb", at = @At("RETURN"))
  private float nanguard$fixMagicStage(float original, DamageSource source, float amount) {
      if (NANGUARD_KILL.get()) return original;
      if (!nanguard$isBad(original)) return original;
      NanguardLog.block("magic-stage", ((LivingEntity) (Object) this).getName().getString(), original, 0.0F);
      return 0.0F;
  }

  @Inject(method = "setHealth", at = @At("HEAD"), cancellable = true)
  private void nanguard$fixHealth(float value, CallbackInfo ci) {
      // Честный /kill пропускаем: ваниль должна убить, даже если значение битое
      if (NANGUARD_KILL.get()) return;
      if (!nanguard$isBad(value) || NANGUARD_REENTRY.get()) return;

      LivingEntity self = (LivingEntity) (Object) this;
      float current = self.getHealth();

      nanguard$dumpBadAttributes(self);

      float fixed;
      if (self.level().isClientSide) {
          fixed = nanguard$isBad(current) ? 0.0F : current;
      } else if (Float.isNaN(value)) {
          fixed = (nanguard$isBad(current) || current <= 0.0F) ? 0.0F : current;
      } else {
          fixed = self.getMaxHealth();
          if (nanguard$isBad(fixed)) fixed = 0.0F;
      }

      NanguardLog.block("health", self.getName().getString(), value, fixed);

      NANGUARD_REENTRY.set(true);
      try {
          self.setHealth(fixed);
      } finally {
          NANGUARD_REENTRY.set(false);
      }
      ci.cancel();
  }

  @Inject(method = "setHealth", at = @At("HEAD"))
  private void nanguard$watchHealth(float value, CallbackInfo ci) {
      if (NANGUARD_REENTRY.get() || NANGUARD_KILL.get()) return;

      LivingEntity self = (LivingEntity) (Object) this;
      float old = self.getHealth();
      if (Float.compare(old, value) == 0) return;

      NanguardWatch.observeHealth(self, old, value);
  }

  @Inject(method = "setAbsorptionAmount", at = @At("HEAD"), cancellable = true)
  private void nanguard$fixAbsorption(float value, CallbackInfo ci) {
      // Честный /kill пропускаем: ваниль бьёт Float.MAX_VALUE, и absorption
      // законно уходит в минус — резать это не нужно
      if (NANGUARD_KILL.get()) return;
      if (!nanguard$isBad(value) || NANGUARD_REENTRY.get()) return;

      LivingEntity self = (LivingEntity) (Object) this;

      NanguardLog.block("absorption", self.getName().getString(), value, 0.0F);

      NANGUARD_REENTRY.set(true);
      try {
          self.setAbsorptionAmount(0.0F);
      } finally {
          NANGUARD_REENTRY.set(false);
      }
      ci.cancel();
  }

  @Inject(method = "setAbsorptionAmount", at = @At("HEAD"), cancellable = true)
  private void nanguard$watchAbsorption(float value, CallbackInfo ci) {
      if (NANGUARD_REENTRY.get() || NANGUARD_KILL.get()) return;

      LivingEntity self = (LivingEntity) (Object) this;
      float old = self.getAbsorptionAmount();
      if (Float.compare(old, value) == 0) return;

      if (NanguardWatch.observeAbsorption(self, old, value)) {
          // [NEG-STUCK]: минус не погас между тиками — «почтовый ящик» протёк.
          // Лог блокировки уже записал NanguardWatch; здесь только сброс поля.
          NANGUARD_REENTRY.set(true);
          try {
              self.setAbsorptionAmount(0.0F);
          } finally {
              NANGUARD_REENTRY.set(false);
          }
          ci.cancel();
      }
  }

  private void nanguard$dumpBadAttributes(LivingEntity self) {
      for (AttributeInstance inst : self.getAttributes().getSyncableAttributes()) {
          double v = inst.getValue();
          if (!Double.isNaN(v) && !Double.isInfinite(v) && Math.abs(v) < NANGUARD_LIMIT) continue;

          StringBuilder sb = new StringBuilder();
          sb.append(inst.getAttribute().getDescriptionId()).append(" = ").append(v);
          sb.append(" (base ").append(inst.getBaseValue()).append(')');
          for (AttributeModifier m : inst.getModifiers()) {
              sb.append("\n  modifier id=").append(m.getId())
                .append(" name=\"").append(m.getName()).append('"')
                .append(" amount=").append(m.getAmount());
          }
          LOGGER.warn("[nanguard] Bad attribute on {}: {}", self.getName().getString(), sb.toString());
      }
  }

  private static boolean nanguard$isBad(float v) {
      return Float.isNaN(v) || Float.isInfinite(v) || Math.abs(v) > NANGUARD_LIMIT;
  }
}
