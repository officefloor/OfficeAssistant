package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Tests {@link ReleaseSettings}.
 *
 * @author Daniel Sagenschneider
 */
public class ReleaseSettingsTest {

	@Test
	public void asConfigured() {
		assertEquals(new ReleaseSettings(1500, "medium"), ReleaseSettings.of("1500", "medium"));
		assertEquals(new ReleaseSettings(800, "critical"), ReleaseSettings.of(" 800 ", " critical "));
	}

	@Test
	public void defaultsWhenNotGiven() {
		assertEquals(ReleaseSettings.DEFAULT, ReleaseSettings.of(null, null));
		assertEquals(ReleaseSettings.DEFAULT, ReleaseSettings.of("", " "));
		assertEquals(new ReleaseSettings(1000, "high"), ReleaseSettings.DEFAULT);
	}

	@Test
	public void defaultsWhenNotValid() {
		for (String lines : new String[] { "0", "-5", "many", "1.5", "99999999999999999999", "1000001" }) {
			assertEquals(ReleaseSettings.DEFAULT_WARN_LINES, ReleaseSettings.of(lines, null).warnLines(), lines);
		}
		for (String severity : new String[] { "HIGH", "severe", "none" }) {
			assertEquals(ReleaseSettings.DEFAULT_FOLLOW_UP, ReleaseSettings.of(null, severity).followUp(), severity);
		}
	}

}
