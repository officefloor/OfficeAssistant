package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link AwsRemoval}: listed first, removed only once the application's
 * name is typed, with its code, the project deleted from this computer once
 * removed, and help asked of the AI when some of
 * it could not be removed.
 *
 * @author Daniel Sagenschneider
 */
public class AwsRemovalTest {

	@TempDir
	Path project;

	private boolean connected = true;

	private boolean releasing = false;

	/**
	 * Properties each run of <code>destroy</code> was given.
	 */
	private final List<Map<String, String>> runs = new ArrayList<>();

	/**
	 * Answers of <code>destroy</code>, in turn.
	 */
	private final List<Map<String, Object>> answers = new ArrayList<>();

	private final List<String> deleted = new ArrayList<>();

	private final List<String> instructions = new ArrayList<>();

	private Release.Turn turn = new Release.Turn(null, "Empty the bucket, then press Remove from AWS again.");

	private AwsRemoval removal;

	@BeforeEach
	public void setUp() throws Exception {
		Files.writeString(this.project.resolve("pom.xml"), "<project><build><plugins><plugin>"
				+ "<artifactId>officebuild-maven-plugin</artifactId><configuration><application>shop</application>"
				+ "<region>eu-west-2</region></configuration></plugin></plugins></build></project>");
		this.removal = new AwsRemoval(() -> this.connected, () -> this.releasing, (folder, properties) -> {
			this.runs.add(properties);
			return this.answers.isEmpty() ? null : this.answers.remove(0);
		}, this.deleted::add, new Release.Ai() {

			@Override
			public Release.Turn turn(String project, String instruction) {
				AwsRemovalTest.this.instructions.add(instruction);
				return AwsRemovalTest.this.turn;
			}
		}, Runnable::run);
	}

	private static Map<String, Object> answer(String status, Object... left) {
		Map<String, Object> answer = new java.util.LinkedHashMap<>();
		answer.put("status", status);
		answer.put("found", List.of(Map.of("kind", "stack", "name", "shop", "region", "eu-west-2"),
				Map.of("kind", "repository", "name", "shop", "region", "eu-west-2")));
		if (left.length > 0) {
			answer.put("left", List.of(left));
		}
		return answer;
	}

	@Test
	public void listedThenRemoved() {
		this.answers.add(answer("confirm_needed"));
		assertEquals(AwsRemoval.STARTED, this.removal.list(this.project, "shop"));
		AwsRemoval.View view = this.removal.view();
		assertEquals("listed", view.state());
		assertEquals("shop", view.application());
		assertEquals(2, view.found().size());
		assertEquals("true", this.runs.get(0).get("officebuild.deleteRepository"), "Repository listed, as it goes too");
		assertNull(this.runs.get(0).get("officebuild.confirm"), "Nothing removed");

		// Only the application's name removes it
		assertEquals(AwsRemoval.WRONG_NAME, this.removal.remove("sho"));
		assertEquals(AwsRemoval.WRONG_NAME, this.removal.remove(""));
		assertEquals(1, this.runs.size(), "Not removed");

		this.answers.add(answer("removed"));
		assertEquals(AwsRemoval.STARTED, this.removal.remove("shop"));
		assertEquals("shop", this.runs.get(1).get("officebuild.confirm"));
		assertEquals("true", this.runs.get(1).get("officebuild.deleteRepository"), "Code in AWS goes too");
		assertEquals("removed", this.removal.view().state());
		assertEquals(List.of("shop"), this.deleted, "Deleted from this computer, to start again");

		// Closed, so nothing is shown
		assertEquals(AwsRemoval.STARTED, this.removal.close());
		assertEquals("idle", this.removal.view().state());
	}

	@Test
	public void removedOnlyOnceListed() {
		assertEquals(AwsRemoval.NOT_LISTED, this.removal.remove("shop"));
		assertTrue(this.runs.isEmpty());
	}

	@Test
	public void nothingThere() {
		this.answers.add(answer("nothing_found"));
		this.removal.list(this.project, "shop");
		assertEquals("nothing", this.removal.view().state());
		assertTrue(this.deleted.isEmpty(), "Nothing confirmed, so kept");
	}

	@Test
	public void notWhileReleasingOrDisconnected() {
		this.releasing = true;
		assertEquals(AwsRemoval.RELEASING, this.removal.list(this.project, "shop"));
		this.releasing = false;
		this.connected = false;
		assertEquals(AwsRemoval.NOT_CONNECTED, this.removal.list(this.project, "shop"));
		assertEquals(AwsRemoval.NO_PROJECT, this.removal.list(null, null));
		assertTrue(this.runs.isEmpty());
	}

	@Test
	public void helpWithWhatIsLeft() {
		this.answers.add(answer("confirm_needed"));
		this.removal.list(this.project, "shop");
		this.answers.add(answer("stack_not_removed", Map.of("kind", "stack", "name", "shop", "region", "eu-west-2",
				"reason", "Files (AWS::S3::Bucket): The bucket you tried to delete is not empty")));
		this.removal.remove("shop");
		AwsRemoval.View view = this.removal.view();
		assertEquals("failed", view.state());
		assertEquals("stack_not_removed", view.failure());
		assertEquals(List.of(Map.of("kind", "stack", "name", "shop", "region", "eu-west-2")), view.left(),
				"AWS's reason only for the AI");
		assertTrue(this.deleted.isEmpty(), "Still in AWS, so kept on this computer");

		// Asked for help, the AI is told what is left and why
		assertEquals(AwsRemoval.STARTED, this.removal.askForHelp());
		String instruction = this.instructions.get(0);
		assertTrue(instruction.contains("shop") && instruction.contains("stack_not_removed"), instruction);
		assertTrue(instruction.contains("The bucket you tried to delete is not empty"), instruction);
		assertTrue(instruction.contains("You can change nothing in AWS"), instruction);
		view = this.removal.view();
		assertEquals("failed", view.state());
		assertEquals("Empty the bucket, then press Remove from AWS again.", view.advice());

		// The AI not answering leaves no advice
		this.turn = new Release.Turn("signed_out", null);
		this.removal.askForHelp();
		assertNull(this.removal.view().advice());
	}

	@Test
	public void failsWithoutAnswer() {
		this.removal.list(this.project, "shop");
		assertEquals("failed", this.removal.view().state());
		assertEquals(AwsRemoval.FAILED, this.removal.view().failure());
		assertFalse(this.removal.isRemoving());
	}

}
