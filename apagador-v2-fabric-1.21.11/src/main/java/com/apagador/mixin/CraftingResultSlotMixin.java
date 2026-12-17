package com.apagador.mixin;

import com.apagador.Apagador;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.RecipeInputInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.CraftingResultSlot;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CraftingResultSlot.class)
public class CraftingResultSlotMixin {
    @Shadow @Final private RecipeInputInventory input;

    // Roda antes de os ingredientes serem consumidos
    @Inject(method = "onTakeItem", at = @At("HEAD"))
    private void apagador$aoCraftar(PlayerEntity player, ItemStack result, CallbackInfo ci) {
        if (!(player instanceof ServerPlayerEntity jogador)) return;
        for (ItemStack s : input.getHeldStacks()) {
            // não apaga se o resultado for o próprio item
            if (!s.isEmpty() && !s.isOf(result.getItem())) Apagador.apagar(jogador, s.getItem());
        }
    }
}
