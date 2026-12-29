package org.sinytra.adapter.test.mc_26_3.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.world.item.ItemStack;

@Mixin(targets = "net.minecraft.core.dispenser.DispenseItemBehavior$10")
public class DispenseItemBehaviorMixin {
    @Inject(method = "execute", at = @At("HEAD"))
    private void dispense(BlockSource source, ItemStack dispensed, CallbackInfoReturnable<ItemStack> cir) {
    }
}
