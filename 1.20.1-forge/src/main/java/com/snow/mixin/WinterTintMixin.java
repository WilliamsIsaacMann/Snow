package com.snow.mixin;

import com.snow.client.MenuWorldController;
import com.snow.world.SnowWorldRules;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Winter colour: in a snowy world every tinted block gets a pale, cold tint
 * instead of its normal one. NOTE: block tints MULTIPLY the texture colour -
 * this can only mute and cool colours, never turn a green leaf white; a truly
 * white look needs texture overrides.
 */
@Mixin(BlockColors.class)
public abstract class WinterTintMixin {
    private static final int WINTER_TINT = 0xD8E4F2;

    // The 4-arg overload (with tint index) is the one the chunk renderer calls -
    // verified against the vanilla jar (BlockColors has a 3-arg and a 4-arg getColor).
    @Inject(method = "getColor(Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;I)I",
            at = @At("HEAD"), cancellable = true)
    private void snow$winterTint(BlockState state, BlockAndTintGetter level, BlockPos pos,
                                 int tintIndex, CallbackInfoReturnable<Integer> callback) {
        if (tintIndex == 0
                && (SnowWorldRules.isSnowy() || MenuWorldController.menuWorldActive())) {
            callback.setReturnValue(WINTER_TINT);
        }
    }
}
