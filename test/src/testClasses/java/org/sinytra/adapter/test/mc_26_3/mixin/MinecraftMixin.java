package org.sinytra.adapter.test.mc_26_3.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

@Mixin(Minecraft.class)
public class MinecraftMixin {
    // NeoForge inserts the input-event local, moving the block position from slot 7 to slot 8.
    @ModifyVariable(
            method = "startAttack",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/BlockHitResult;getBlockPos()Lnet/minecraft/core/BlockPos;",
                    shift = At.Shift.BY,
                    by = 2),
            index = 7)
    private BlockPos modifyAttackedPos(BlockPos pos) {
        return pos;
    }

    @ModifyExpressionValue(
            method = "startAttack()Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/BlockHitResult;getBlockPos()Lnet/minecraft/core/BlockPos;"))
    private BlockPos modifyAttackedPosExpected(BlockPos pos) {
        return pos;
    }
}
