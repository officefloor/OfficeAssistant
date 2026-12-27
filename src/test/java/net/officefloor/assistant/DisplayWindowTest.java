package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.assistant.DisplayWindow.Geometry;
import net.officefloor.assistant.DisplayWindow.Screen;

/**
 * Tests {@link DisplayWindow} scaling each window as the person's page shows.
 *
 * @author Daniel Sagenschneider
 */
public class DisplayWindowTest {

	@TempDir
	Path folder;

	/**
	 * What xpra lists for a desktop shown at twice its size, as the client tells
	 * the display a scale of one.
	 */
	private static final String DOUBLED = """
			client.0.monitors.0.geometry=(0, 0, 3456, 2160)
			client.0.monitors.0.primary=True
			client.0.monitors.0.scale-factor=1
			client.0.monitors.0.workarea=(0, 64, 3456, 2096)
			display.dpi.value=96
			""";

	@Test
	public void displayAloneSaysAScaleOfOne() {
		assertEquals(new Screen(new Geometry(0, 64, 3456, 2096), 1), DisplayWindow.screen(DOUBLED, null));
	}

	@Test
	public void scaledAsThePageShows() {
		Path file = this.folder.resolve("config").resolve("scale");
		assertEquals(0, DisplayWindow.getPageScale(file), "Not said yet");
		Screen screen = DisplayWindow.screen(DOUBLED, null);
		assertEquals(screen, DisplayWindow.scaled(screen, DisplayWindow.getPageScale(file)), "As the display says");

		DisplayWindow.setPageScale(file, 2);
		assertEquals(2, DisplayWindow.getPageScale(file), "Kept for when Office Assistant starts again");
		assertEquals(new Screen(new Geometry(0, 64, 3456, 2096), 2),
				DisplayWindow.scaled(screen, DisplayWindow.getPageScale(file)));
		assertNull(DisplayWindow.scaled(null, 2), "No screen attached");
	}

	@Test
	public void browserGivenTheScale() {
		Screen screen = DisplayWindow.scaled(DisplayWindow.screen(DOUBLED, null), 2);
		Geometry at = DisplayWindow.first(screen);
		List<String> command = new WebWindow(this.folder.resolve("web")).command(List.of(), "about:blank", at, screen,
				null);
		assertTrue(command.contains("--force-device-scale-factor=2"), String.join(" ", command));
	}

	@Test
	public void roundedAsDesktopsScale() {
		assertEquals(1.67, DisplayWindow.roundScale(1.6666666269302368), "GNOME's 167%");
		assertEquals(1.25, DisplayWindow.roundScale(1.25));
		assertEquals(1, DisplayWindow.roundScale(0.9), "Never smaller");
		assertEquals(4, DisplayWindow.roundScale(6), "Never larger than four");
		assertEquals(0, DisplayWindow.roundScale(0));
		assertEquals(0, DisplayWindow.roundScale(Double.NaN));
		assertEquals(0, DisplayWindow.roundScale(Double.POSITIVE_INFINITY));
	}

	@Test
	public void notAScaleIsNotKept() throws Exception {
		Path file = this.folder.resolve("scale");
		DisplayWindow.setPageScale(file, 0);
		assertTrue(Files.notExists(file));
		Files.writeString(file, "not a number");
		assertEquals(0, DisplayWindow.getPageScale(file));
	}

}
