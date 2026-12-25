package net.runelite.client.plugins.inferno;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import javax.inject.Inject;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;

/** Above the chat box, on the right: ticks until the next wave's monsters spawn. */
class WaveTimerOverlay extends OverlayPanel
{
	private final InfernoPlugin plugin;
	private final InfernoConfig config;

	@Inject
	private WaveTimerOverlay(InfernoPlugin plugin, InfernoConfig config)
	{
		super(plugin);
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.ABOVE_CHATBOX_RIGHT);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		int ticks = plugin.getNextWaveTicks();
		if (!config.waveTimer() || ticks <= 0)
		{
			return null;
		}
		panelComponent.getChildren().add(LineComponent.builder()
			.left("Next wave")
			.right(Integer.toString(ticks))
			.rightColor(ticks <= 2 ? Color.RED : Color.WHITE)
			.build());
		return super.render(graphics);
	}
}
