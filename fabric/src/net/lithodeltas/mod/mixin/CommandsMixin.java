package net.lithodeltas.mod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.brigadier.CommandDispatcher;

import net.lithodeltas.mod.DeltaCommands;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

/**
 * Adds the delta commands (/locate delta, /lithodeltas survey) when the server builds its
 * command tree.
 */
@Mixin(Commands.class)
public abstract class CommandsMixin {

    @Shadow
    public abstract CommandDispatcher<CommandSourceStack> getDispatcher();

    /**
     * After the vanilla commands are registered, add ours.
     *
     * Args:
     *     selection
     *         Which commands this tree is for.
     *     context
     *         Registry access for arguments.
     *     info
     *         Mixin callback info.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Registers commands.
     *
     * Raises:
     *     None
     */
    @Inject(method = "<init>", at = @At("TAIL"))
    private void lithodeltas$addCommands(
            Commands.CommandSelection selection,
            CommandBuildContext context,
            CallbackInfo info
    ) {
        DeltaCommands.register(getDispatcher(), context);
    }
}
