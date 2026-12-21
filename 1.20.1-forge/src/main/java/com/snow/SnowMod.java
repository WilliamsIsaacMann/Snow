package com.snow;

import net.minecraftforge.fml.common.Mod;

/**
 * Entry point for Snow, a client-side mood mod.
 *
 * <p>Everything visual lives behind {@code snow.mixins.json}'s client section, so a
 * dedicated server never touches the rendering classes. No registries are needed yet:
 * the mod is pure client behavior plus a mixin into the title screen.</p>
 */
@Mod(Constants.MODID)
public final class SnowMod {
}
