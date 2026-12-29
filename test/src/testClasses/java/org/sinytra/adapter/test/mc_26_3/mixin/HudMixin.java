package org.sinytra.adapter.test.mc_26_3.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.contextualbar.ContextualBar;

@Mixin(Hud.class)
public class HudMixin {
    @WrapOperation(
            method = "extractHotbarAndDecorations",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
    private void skipContextualBar(ContextualBar instance, GuiGraphicsExtractor graphics, DeltaTracker tracker,
            Operation<Void> original) {
        original.call(instance, graphics, tracker);
    }

    @WrapOperation(
            method = "extractContextualInfoBar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
    private void skipContextualBarExpected(ContextualBar instance, GuiGraphicsExtractor graphics, DeltaTracker tracker,
            Operation<Void> original) {
        original.call(instance, graphics, tracker);
    }

    @WrapOperation(
            method = "extractHotbarAndDecorations",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
    private void skipContextualBarBackground(ContextualBar instance, GuiGraphicsExtractor graphics,
            DeltaTracker tracker, Operation<Void> original) {
        original.call(instance, graphics, tracker);
    }

    @WrapOperation(
            method = "extractContextualInfoBarBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
    private void skipContextualBarBackgroundExpected(ContextualBar instance, GuiGraphicsExtractor graphics,
            DeltaTracker tracker, Operation<Void> original) {
        original.call(instance, graphics, tracker);
    }

    @ModifyConstant(method = "extractVehicleHealth", constant = @Constant(intValue = 39))
    private int raiseVehicleHearts(int bottom) {
        return bottom + 10;
    }

    @ModifyExpressionValue(
            method = "extractVehicleHealth(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/Hud;rightHeight:I", ordinal = 0))
    private int raiseVehicleHeartsExpected(int bottom) {
        return bottom + 10;
    }
}
