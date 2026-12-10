package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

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

	@Test
	public void deployStepsFromWhatOfficeBuildSays() {
		// As OfficeBuild said in a real deploy
		assertEquals("deploy_preparing", GoingLive.deployStep("Packaged code of app in /work/shop/app/target/code/app.zip"));
		assertEquals("deploy_preparing", GoingLive.deployStep("Described component app in /work/shop/app/component.json"));
		assertEquals("deploy_code", GoingLive.deployStep("Updating danza-loca-code"));
		assertEquals("deploy_uploading", GoingLive.deployStep("Uploading code of app"));
		assertEquals("deploy_protection", GoingLive.deployStep("Creating danza-loca-edgefirst"));
		assertEquals("deploy_waiting", GoingLive.deployStep("Waiting for danza-loca to finish changing"));
		assertEquals("deploy_application", GoingLive.deployStep("Updating danza-loca"));
		assertEquals("deploy_address",
				GoingLive.deployStep("Giving the application its address https://d33y1ns8r48dhw.cloudfront.net"));
		assertEquals("deploy_clearing", GoingLive.deployStep("Removing danza-loca-edgelast, which failed to be created"));
		assertEquals("deploy_plan", GoingLive.deployStep("Creating danza-loca-edgelast"));
		assertEquals("deploy_secrets", GoingLive.deployStep("Making secret signing"));

		// Not a new step, so the step before is still shown
		assertNull(GoingLive.deployStep("danza-loca-code is unchanged"));
		assertNull(GoingLive.deployStep("skip non existing resourceDirectory /work/shop/app/src/test/resources"));
		assertNull(GoingLive.deployStep(null));
	}

	@Test
	public void deployPartsFromWhatOfficeBuildSays() {
		assertEquals(new Release.Parts(3, 12), GoingLive.deployParts("Made 3 of 12 parts of danza-loca"));
		assertEquals(new Release.Parts(0, 4), GoingLive.deployParts("Made 0 of 4 parts of danza-loca-edgefirst"));
		assertEquals(null, GoingLive.deployParts("Creating danza-loca"));
		assertEquals(null, GoingLive.deployParts("Made secret key of app"));
		assertEquals(null, GoingLive.deployParts(null));
	}

}
