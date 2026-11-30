package net.lithodeltas.mod.client;

import net.lithodeltas.menu.MenuEntry;
import net.lithodeltas.menu.MenuState;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

/**
 * A slider for one number setting. Its position is the value within the setting's range;
 * moving it writes the value into the screen's edit state and tells the screen.
 */
final class SettingSlider extends AbstractSliderButton {

    private final MenuEntry entry;
    private final MenuState state;
    private final Runnable onChange;

    /**
     * Create a slider.
     *
     * Args:
     *     x
     *         Left edge.
     *     y
     *         Top edge.
     *     width
     *         Width.
     *     height
     *         Height.
     *     entry
     *         The setting.
     *     state
     *         The screen's edit state.
     *     onChange
     *         Called after the value changed by dragging.
     *
     * Returns:
     *     A new slider.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    SettingSlider(
            int x,
            int y,
            int width,
            int height,
            MenuEntry entry,
            MenuState state,
            Runnable onChange
    ) {
        super(x, y, width, height, Component.empty(), share(entry, state.number(entry)));
        this.entry = entry;
        this.state = state;
        this.onChange = onChange;
    }

    /**
     * Move the slider to the state's current value (after typing, a preset or a reset).
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Moves the handle.
     *
     * Raises:
     *     None
     */
    void follow() {
        this.value = share(entry, state.number(entry));
    }

    @Override
    protected void updateMessage() {
        setMessage(Component.empty());
    }

    @Override
    protected void applyValue() {
        double number = entry.min() + value * (entry.max() - entry.min());
        state.setNumber(entry, number);
        onChange.run();
    }

    /**
     * A value's position within the setting's range, 0..1.
     *
     * Args:
     *     entry
     *         The setting.
     *     number
     *         The value.
     *
     * Returns:
     *     The share.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double share(
            MenuEntry entry,
            double number
    ) {
        double range = entry.max() - entry.min();

        if (range <= 0) {
            return 0;
        }

        return Math.max(0, Math.min(1, (number - entry.min()) / range));
    }
}
