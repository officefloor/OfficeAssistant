package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link GoingLive}.
 *
 * @author Daniel Sagenschneider
 */
public class GoingLiveTest {

	@Test
	public void nothingRunWhileNotConnected(@TempDir Path folder) {
		GoingLive live = new GoingLive(() -> false);
		assertFalse(live.isConnected());
		assertEquals(new Release.Live.Answer(Release.NOT_CONNECTED, null), live.deploy(folder));
		assertEquals(new Release.Live.Answer(Release.NOT_CONNECTED, null), live.push(folder));
	}

	@Test
	public void failsWithoutAnApplication(@TempDir Path folder) {
		// No project to deploy, so failed, never thrown
		GoingLive live = new GoingLive(() -> true);
		assertEquals(Release.DEPLOY_FAILED, live.deploy(folder).status());
		assertEquals(Release.PUSH_FAILED, live.push(folder).status());
	}

}
