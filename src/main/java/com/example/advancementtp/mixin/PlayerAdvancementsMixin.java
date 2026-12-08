package com.example.advancementtp.mixin;

import com.example.advancementtp.StructureTeleporter;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerAdvancements.class)
public class PlayerAdvancementsMixin {

    @Shadow
    private ServerPlayer player;

    @Inject(method = "award", at = @At("RETURN"))
    private void onAdvancementAwarded(AdvancementHolder holder, String criterionKey, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValue()
                && holder.value().display().isPresent()
                && player.getAdvancements().getOrStartProgress(holder).isDone()) {
            StructureTeleporter.teleportToRandomStructure(player);
        }
    }
}