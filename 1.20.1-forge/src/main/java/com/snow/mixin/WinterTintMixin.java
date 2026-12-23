package com.snow.mixin;

import com.snow.world.SnowWorldRules;
import net.minecraft.client.renderer.block.BlockColors;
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

    @Inject(method = "getColor", at = @At("HEAD"), cancellable = true)
    private static void snow$winterTint(BlockState state, BlockAndTintGetter level,
                                        BlockPos pos, int tintIndex,
                                        CallbackInfoReturnable<Integer> callback) {
        if (tintIndex == 0 && SnowWorldRules.isSnowy()) {
            callback.setReturnValue(WINTER_TINT);
        }
    }
}
