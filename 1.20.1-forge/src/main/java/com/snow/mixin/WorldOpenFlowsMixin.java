package com.snow.mixin;

import com.snow.menu.MenuWorldController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Disconnects the title-screen menu world BEFORE {@code WorldLoader.load} reloads
 * the client's datapacks / dynamic registries.
 *
 * <p>When a real world is opened from the world list, vanilla calls
 * {@code WorldOpenFlows.loadWorldDataBlocking} (WorldLoader.load) on the render thread
 * BEFORE {@code Minecraft.doWorldLoad}. During that window the old menu world's
 * integrated server is still streaming chunk packets to the client, and the
 * registry reload invalidates the palette IdMaps those packets decode against.
 * The observed result on 1.20.1 Forge 47.4.28 (Apple M4) was 10 repeated
 * {@code IllegalArgumentException: No value with id -1} errors in
 * {@code ClientboundLevelChunkWithLightPacket -> LevelChunkSection.read}, a
 * corrupted client chunk cache and a 120 s stall on ProgressScreen.</p>
 *
 * <p>Hooking this earlier entry point closes the old menu-world connection
 * before any datapack/registry work begins; {@link MinecraftWorldLoadMixin}
 * remains as a second safety net for world creation paths that do not call
 * WorldLoader.load on the render thread. {@code beforeWorldLoad} is a no-op
 * unless the active level is the menu world.</p>
 */
@Mixin(WorldOpenFlows.class)
public abstract class WorldOpenFlowsMixin {
    @Inject(method = "loadWorldDataBlocking(Lnet/minecraft/server/WorldLoader$PackConfig;"
            + "Lnet/minecraft/server/WorldLoader$WorldDataSupplier;"
            + "Lnet/minecraft/server/WorldLoader$ResultFactory;)Ljava/lang/Object;",
            at = @At("HEAD"))
    private void snow$disableMenuWorldBeforeDatapackLoad(Object packConfig,
                                                         Object dataSupplier,
                                                         Object resultFactory,
                                                         CallbackInfoReturnable<Object> callback) {
        MenuWorldController.beforeWorldLoad(Minecraft.getInstance(), "datapack reload", false);
    }
}
