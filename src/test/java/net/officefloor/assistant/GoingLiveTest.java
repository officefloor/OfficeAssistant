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

	/**
	 * Commit of a release branch as last seen.
	 */
	private static final String LOCK = "0123456789abcdef0123456789abcdef01234567";

	@Test
	public void nothingRunWhileNotConnected(@TempDir Path folder) {
		GoingLive live = new GoingLive(() -> false);
		assertFalse(live.isConnected());
		assertEquals(new Release.Live.Operations(Release.NOT_CONNECTED), live.operations(folder));
		assertEquals(new Release.Live.SetUp(Release.NOT_CONNECTED, null), live.setUp(folder, (done, of) -> {
		}));
		assertEquals(Release.NOT_INVESTIGATING, live.investigate(folder));
		assertEquals(new Release.Live.Answer(Release.NOT_CONNECTED, null), live.push(folder, Git.MAIN));
		assertEquals(Release.NOT_CONNECTED, live.deleteBranch(folder, Change.RELEASE_BRANCH, LOCK));
		assertEquals(new Release.Live.Answer(Release.NOT_CONNECTED, null),
				live.lease(folder, Change.RELEASE_BRANCH, null));
		assertEquals(new Release.Live.Run(Release.NOT_CONNECTED, null), live.run(folder, "abc", false));
		assertEquals(new Release.Live.Answer(Release.NOT_CONNECTED, null), live.deployed(folder, true));
		assertEquals(Release.NOT_CONNECTED, live.fetch(folder));
	}

	@Test
	public void failsWithoutAnApplication(@TempDir Path folder) {
		// No project, so failed, never thrown
		GoingLive live = new GoingLive(() -> true);
		assertEquals(new Release.Live.Operations(Release.FAILED), live.operations(folder));
		assertEquals(Release.SET_UP_FAILED, live.setUp(folder, (done, of) -> {
		}).status());
		assertEquals(Release.PUSH_FAILED, live.push(folder, Change.RELEASE_BRANCH).status());
		assertEquals(Release.FAILED, live.deleteBranch(folder, Change.RELEASE_BRANCH, LOCK));
		assertEquals(Release.PUSH_FAILED, live.lease(folder, Change.RELEASE_BRANCH, LOCK).status());
		assertEquals(new Release.Live.Run(Release.FAILED, null), live.run(folder, "abc", true));
		assertEquals(Release.FAILED, live.deployed(folder, false).status());
		assertEquals(Release.FAILED, live.fetch(folder));
	}

	@Test
	public void pipelineReadFromTheOperationsStacksAnswer() {
		assertEquals(new Release.Live.Pipeline("ap-southeast-2", "shop", 1),
				GoingLive.pipeline(java.util.Map.of("status", "current", "version", 1, "application", "shop", "region",
						"ap-southeast-2")));
		assertEquals(null, GoingLive.pipeline(java.util.Map.of("status", "none")), "Not made");
	}

	@Test
	public void partsOfTheApplicationAreRead() {
		assertEquals(new Release.Parts(12, 30),
				GoingLive.partsMade(java.util.Map.of("run", "running", "parts_made", 12, "parts_of", 30)));
		assertEquals(null, GoingLive.partsMade(java.util.Map.of("run", "running")));
	}

	@Test
	public void partsMadeAreRead() {
		assertEquals(new Release.Parts(3, 14), GoingLive.parts("Made 3 of 14 parts of shop-operations"));
		assertEquals(null, GoingLive.parts("Creating shop-operations"));
	}

}
