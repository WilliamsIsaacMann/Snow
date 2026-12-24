package com.snow.mixin;

import com.snow.client.SnowIceTint;
import com.snow.worldgen.SnowWorldRules;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Ice-white tint for all blocks while a Snow-generated world is active. Hooks the 4-arg
 * {@code BlockColors.getColor(BlockState, BlockAndTintGetter, BlockPos, int)} overload - the
 * one the chunk renderer calls (the 3-arg overload delegates to it). Gated on
 * {@link SnowWorldRules#isActive()} so the menu world and normal worlds keep vanilla colours.
 *
 * <p>Note: block tints multiply the texture colour - the pure-white look of grass/plants comes
 * from the white biome colours + the white texture overrides under assets/minecraft/textures.</p>
 */
@Mixin(BlockColors.class)
public abstract class BlockColorsTintMixin {
    @Inject(method = "getColor(Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;I)I",
            at = @At("RETURN"), cancellable = true)
    private void snow$iceWhiteTint(BlockState state, BlockAndTintGetter level, BlockPos pos,
                                   int tintIndex, CallbackInfoReturnable<Integer> callback) {
        if (SnowWorldRules.isActive()) {
            callback.setReturnValue(SnowIceTint.apply(callback.getReturnValue()));
        }
    }
}
