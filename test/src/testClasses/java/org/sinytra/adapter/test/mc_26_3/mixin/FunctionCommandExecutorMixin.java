package org.sinytra.adapter.test.mc_26_3.mixin;

import com.mojang.brigadier.context.CommandContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;

@Mixin(targets = "net.minecraft.server.commands.FunctionCommand$1")
public class FunctionCommandExecutorMixin {
    @Inject(method = "arguments", at = @At("HEAD"))
    private void readArguments(CommandContext<CommandSourceStack> context, CallbackInfoReturnable<CompoundTag> cir) {
    }
}
