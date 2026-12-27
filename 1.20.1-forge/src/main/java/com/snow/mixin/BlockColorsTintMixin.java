package com.snow.mixin;

import com.snow.client.SnowIceTint;
import com.snow.worldgen.SnowWorldRules;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Ice-white tint for all colour-tinted blocks while a Snow-generated world is active. Hooks the
 * 4-arg {@code BlockColors.getColor(BlockState, BlockAndTintGetter, BlockPos, int)} overload -
 * the one the chunk renderer calls (the 3-arg overload delegates to it). Gated on
 * {@link SnowWorldRules#isActive()} so the menu world and normal worlds keep vanilla colours.
 *
 * <p>Every tint provider is forced to pure white before the configurable ice-white tint is
 * applied. Simply multiplying the vanilla colour is not enough: spruce leaves use the hardcoded
 * {@code FoliageColor.getEvergreenColor()} and birch leaves {@code getBirchColor()}, so they
 * stayed dark green no matter how white the biome foliage colour was.</p>
 *
 * <p>Leaves ({@link LeavesBlock}) get an exact neutral white tint (0xFFFFFF) instead of the
 * ice-blue tint: their texture override is already vanilla-desaturated grayscale blended 90%
 * toward white (preserving ~10% of the original leaf's dark/light veins and the cutout alpha),
 * so a neutral tint keeps the darkened leaf detail pure grayscale white rather than tinting it
 * blue. Every other tinted block (grass, plants) keeps the ice-white tint.</p>
 */
@Mixin(BlockColors.class)
public abstract class BlockColorsTintMixin {
    private static final int WHITE = 0xFFFFFF;

    @Inject(method = "getColor(Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;I)I",
            at = @At("RETURN"), cancellable = true)
    private void snow$iceWhiteTint(BlockState state, BlockAndTintGetter level, BlockPos pos,
                                   int tintIndex, CallbackInfoReturnable<Integer> callback) {
        if (SnowWorldRules.isActive()) {
            if (state.getBlock() instanceof LeavesBlock) {
                callback.setReturnValue(WHITE); // neutral pure white so grayscale leaf detail stays neutral
            } else {
                callback.setReturnValue(SnowIceTint.apply(WHITE));
            }
        }
    }
}
