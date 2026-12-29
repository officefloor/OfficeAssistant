package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the {@link Change}, with Git itself, in a project of the test's own.
 *
 * @author Daniel Sagenschneider
 */
public class ChangeTest {

	@TempDir
	Path folder;

	@TempDir
	Path home;

	/**
	 * Time each change starts at.
	 */
	private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-05T10:15:00Z"));

	/**
	 * The AI's provider.
	 */
	private final AtomicReference<String> provider = new AtomicReference<>("claude");

	private Change change;

	private Path project;

	@BeforeEach
	public void setUp() throws Exception {
		Path questions = this.folder.resolve("questions.json");
		Files.writeString(questions, QuestionsTest.QUESTIONS);
		Clock clock = new Clock() {
			@Override
			public ZoneOffset getZone() {
				return ZoneOffset.UTC;
			}

			@Override
			public Clock withZone(java.time.ZoneId zone) {
				return this;
			}

			@Override
			public Instant instant() {
				return ChangeTest.this.now.get();
			}
		};
		this.change = new Change(new Questions(questions.toString(), this.home),
				Person.of("jsmith", "Jo Smith", "assistant"), this.provider::get, clock);

		// A project, as seeded from the template
		this.project = this.folder.resolve("my-application");
		Files.createDirectories(this.project.resolve("changes"));
		Files.writeString(this.project.resolve("pom.xml"), "<project/>");
		Files.writeString(this.project.resolve("AGENTS.md"), "# My application\n\nBuild it well.\n");
		Files.writeString(this.project.resolve("changes/README.md"), "Each change's history.\n");
		Files.writeString(this.project.resolve(".gitignore"), "target/\n");
	}

	@Test
	public void aNewProjectStartsWithItsQuestions() throws Exception {
		assertNull(this.change.view(this.project), "Not yet a repository");
		this.change.prepare(this.project, false);

		// The template on main, then the change on its branch, both made for the person
		assertEquals(List.of("Start the change 2026-12-05T10-15-00Z, with its questions",
				"Set up my-application from the template"), this.git("log", "--format=%s"));
		assertEquals(List.of("Jo Smith <jsmith-officeassistant@officefloor>"), distinct(this.git("log", "--format=%an <%ae>")));
		assertEquals("change/2026-12-05T10-15-00Z", this.git("branch", "--show-current").get(0));
		assertEquals(new Change.View("new", "2026-12-05T10-15-00Z"), this.change.view(this.project));

		// Its questions, with the name, as the person has not named it
		String questions = Files.readString(this.changeFile("questions.json"));
		assertTrue(questions.contains("\"set\" : \"project\""), questions);
		assertTrue(questions.contains("What would you like to call it?"), questions);

		// The guidance in AGENTS.md, keeping what was there
		String agents = Files.readString(this.project.resolve("AGENTS.md"));
		assertTrue(agents.startsWith("# My application\n\nBuild it well.\n\n" + Change.SECTION_START), agents);
		assertTrue(agents.contains("* Ask one question at a time."), agents);
		assertTrue(agents.contains("Every question needs an answer."), agents);
		assertTrue(agents.contains("opens the conversation for them with `" + Change.OPENING + "`"), agents);
		assertTrue(agents.contains("changes/2026-12-05T10-15-00Z/requirements.json"), agents);

		// Preparing again changes nothing
		this.change.prepare(this.project, false);
		assertEquals(2, this.git("log", "--format=%s").size());
	}

	@Test
	public void writesIntoTheTemplatesSection() throws Exception {
		// As OfficeTemplate's AGENTS.md marks it
		Files.writeString(this.project.resolve("AGENTS.md"), "# Guide\n\nIntro.\n\n" + Change.SECTION_START
				+ "\n## This change\n\nWritten when each change starts.\n" + Change.SECTION_END + "\n\n## The application\n");
		this.change.prepare(this.project, false);
		String agents = Files.readString(this.project.resolve("AGENTS.md"));
		assertTrue(agents.startsWith("# Guide\n\nIntro.\n\n" + Change.SECTION_START + "\n## This change\n\nThis change is"),
				agents);
		assertTrue(agents.endsWith(Change.SECTION_END + "\n\n## The application\n"), agents);
		assertFalse(agents.contains("Written when each change starts."), agents);
		assertEquals(1, agents.split(Change.SECTION_START, -1).length - 1, agents);
	}

	@Test
	public void aProjectThePersonNamedIsNotAskedItsName() throws Exception {
		this.change.prepare(this.project, true);
		assertFalse(Files.readString(this.changeFile("questions.json")).contains("What would you like to call it?"));
	}

	@Test
	public void buildingStartsOnceTheRequirementsAreWritten() throws Exception {
		this.change.prepare(this.project, false);

		// Not yet written
		assertNull(this.change.takeRequirements(this.project));

		// Written without every answer, so not yet taken
		this.writeRequirements("project", answer("business", "We bake cakes."));
		assertNull(this.change.takeRequirements(this.project));
		assertEquals("new", this.change.view(this.project).stage());

		// Every question answered
		this.writeRequirements("project", answer("business", "We bake cakes."), answer("name", "Cake Orders"));
		Change.Requirements requirements = this.change.takeRequirements(this.project);
		assertEquals(new Change.Requirements("2026-12-05T10-15-00Z", "Cake Orders"), requirements);
		assertEquals(new Change.View("prototyping", "2026-12-05T10-15-00Z", true), this.change.view(this.project),
				"Waits for its first build");

		// Committed under the person, made by the AI, with who gave the answers
		assertEquals("Write the requirements of the change 2026-12-05T10-15-00Z", this.git("log", "-1", "--format=%s").get(0));
		assertEquals("Jo Smith <jsmith-claude@officefloor>", this.git("log", "-1", "--format=%an <%ae>").get(0));
		String written = Files.readString(this.changeFile("requirements.json"));
		assertTrue(written.contains("\"login\" : \"jsmith\""), written);
		assertTrue(written.contains("\"name\" : \"Jo Smith\""), written);
		assertTrue(Files.readString(this.project.resolve("AGENTS.md")).contains("Build what they ask for"));
		assertTrue(Files.readString(this.project.resolve("AGENTS.md")).contains(Release.NARRATE),
				"Says what it is doing as it builds, as the person watches");
		assertTrue(this.git("status", "--porcelain").isEmpty(), "Everything committed");

		// Taken once only
		assertNull(this.change.takeRequirements(this.project));
	}

	@Test
	public void aFirstReleaseGoingLiveIsNotTakenForANewProject() throws Exception {
		this.change.prepare(this.project, false);
		String id = "2026-12-05T10-15-00Z";
		this.writeRequirements("project", answer("business", "We bake cakes."), answer("name", "Cake Orders"));
		assertNotNull(this.change.takeRequirements(this.project));

		// On main a moment before the release branch is merged into it, when the page may ask
		this.git("switch", "--quiet", "--create", Change.RELEASE_BRANCH, "change/" + id);
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "--quiet", "--allow-empty",
				"--message", "Release the change " + id + "\n\n" + Change.RELEASE_CHANGE + ": " + id);
		this.git("switch", "--quiet", "main");
		assertEquals(new Change.View("releasing", id), this.change.view(this.project));

		// So no change is started, which would be in the way of the release
		this.now.set(Instant.parse("2026-12-05T11:00:00Z"));
		this.change.prepare(this.project, true);
		assertEquals("main", this.git("branch", "--show-current").get(0));

		// Merged, it is released, before and after the release branch goes
		this.release(Change.RELEASE_BRANCH);
		assertEquals(new Change.View("released", null), this.change.view(this.project));
		this.git("branch", "--quiet", "--delete", "--force", Change.RELEASE_BRANCH);
		assertEquals(new Change.View("released", null), this.change.view(this.project));
	}

	@Test
	public void aChangeAfterAReleaseHasTheLighterQuestions() throws Exception {
		this.change.prepare(this.project, false);
		assertNull(this.change.trying(this.project), "Nothing to try while a new project is asked its questions");
		this.writeRequirements("project", answer("business", "We bake cakes."), answer("name", "Cake Orders"));
		assertNotNull(this.change.takeRequirements(this.project));
		assertEquals(new Change.Trying("2026-12-05T10-15-00Z", "2026-12-05T10-15-00Z/0000", null),
				this.change.trying(this.project));

		// Released: merged to main
		this.release("change/2026-12-05T10-15-00Z");
		assertEquals(new Change.View("released", null), this.change.view(this.project));
		Change.Trying released = new Change.Trying("2026-12-05T10-15-00Z", "2026-12-05T10-15-00Z/0000", null);
		assertEquals(released, this.change.trying(this.project));

		// Preparing again starts nothing, as it was released
		this.change.prepare(this.project, false);
		assertEquals("main", this.git("branch", "--show-current").get(0));

		// The person asks for something
		this.now.set(Instant.parse("2026-12-06T09:00:00Z"));
		assertEquals(Change.Status.STARTED, this.change.start(this.project, true));
		assertEquals(new Change.View("gathering", "2026-12-06T09-00-00Z"), this.change.view(this.project));
		String questions = Files.readString(this.changeFile("questions.json"));
		assertTrue(questions.contains("\"set\" : \"change\""), questions);
		assertTrue(Files.readString(this.project.resolve("AGENTS.md")).contains("`skipped` set to `true`"));
		assertTrue(Files.readString(this.project.resolve("AGENTS.md")).contains(Change.BUILDING),
				"The AI is told how building starts");
		assertEquals(Change.Status.ALREADY_STARTED, this.change.start(this.project, true));
		assertEquals(released, this.change.trying(this.project), "What is done before its first prompt is the release's");

		// A fix, so its questions are skipped, and nothing is renamed
		this.writeRequirements("change", answer("what", "The total is wrong."), skipped("example"));
		assertEquals(new Change.Requirements("2026-12-06T09-00-00Z", null), this.change.takeRequirements(this.project));
		assertEquals("prototyping", this.change.view(this.project).stage());
		assertEquals(new Change.Trying("2026-12-06T09-00-00Z", "2026-12-05T10-15-00Z/0000", "2026-12-05T10-15-00Z/0000"),
				this.change.trying(this.project), "Until its first prompt, what is tried is the release");
	}

	@Test
	public void eachPromptIsKeptWithItsChange() throws Exception {
		this.change.prepare(this.project, false);
		String id = "2026-12-05T10-15-00Z";
		Change.Prompt asking = new Change.Prompt(Instant.parse("2026-12-05T10:16:00Z"), "We bake cakes.",
				"What is it called?");
		assertNull(this.change.keepPrompt(this.project, asking), "Answering the questions is not a prompt");
		this.writeRequirements("project", answer("business", "We bake cakes."), answer("name", "Cake Orders"));
		assertNotNull(this.change.takeRequirements(this.project));

		// The AI changes the application, as the person tried the template
		Files.writeString(this.project.resolve("pom.xml"), "<project><!-- orders --></project>");
		Files.writeString(this.changeFile("0000.usage.jsonl"), "{\"usage\":\"page\"}\n");
		assertTrue(this.change.view(this.project).building());
		assertEquals("0001", this.change.keepPrompt(this.project, new Change.Prompt(
				Instant.parse("2026-12-05T10:20:00Z"), "Add an order page.", "I added the order page.")));
		assertFalse(this.change.view(this.project).building(), "Built, so the first build is not started again");

		// Committed under the person, made by the AI, with the change and the usage before it
		assertEquals("Prompt 0001 of the change " + id, this.git("log", "-1", "--format=%s").get(0));
		assertEquals("Jo Smith <jsmith-claude@officefloor>", this.git("log", "-1", "--format=%an <%ae>").get(0));
		assertEquals(List.of("changes/" + id + "/0000.usage.jsonl", "changes/" + id + "/0001.json", "pom.xml"),
				this.git("show", "--name-only", "--format=", "HEAD").stream().sorted().toList());
		assertTrue(this.git("status", "--porcelain").isEmpty(), "Everything committed");
		String kept = Files.readString(this.changeFile("0001.json"));
		for (String expected : List.of("\"version\" : 1", "\"given\" : \"2026-12-05T10:20:00Z\"",
				"\"login\" : \"jsmith\"", "\"name\" : \"Jo Smith\"", "\"prompt\" : \"Add an order page.\"",
				"\"response\" : \"I added the order page.\"")) {
			assertTrue(kept.contains(expected), expected + " in " + kept);
		}
		assertEquals(new Change.Trying(id, id + "/0001", null), this.change.trying(this.project));
		String version = Change.version(this.project);
		assertNotNull(version);

		// Numbered in order, even with nothing changed
		Files.writeString(this.changeFile("0001.usage.jsonl"), "{\"usage\":\"page\"}\n");
		assertEquals("0002", this.change.keepPrompt(this.project,
				new Change.Prompt(Instant.parse("2026-12-05T10:30:00Z"), "Is it saved?", "Yes, each order is.")));
		assertEquals(new Change.Trying(id, id + "/0002", null), this.change.trying(this.project));
		assertEquals(version, Change.version(this.project), "Its history changes nothing that runs");

		// Once released, what is tried belongs to its last prompt, until the next change's first
		this.release("change/" + id);
		assertEquals(version, Change.version(this.project), "Released as it was");
		Change.Trying released = new Change.Trying(id, id + "/0002", null);
		assertEquals(released, this.change.trying(this.project));
		this.now.set(Instant.parse("2026-12-06T09:00:00Z"));
		assertEquals(Change.Status.STARTED, this.change.start(this.project, true));
		assertEquals(released, this.change.trying(this.project));
		this.writeRequirements("change", answer("what", "The total is wrong."), skipped("example"));
		assertNotNull(this.change.takeRequirements(this.project));
		String next = "2026-12-06T09-00-00Z";
		assertEquals(new Change.Trying(next, id + "/0002", id + "/0002"), this.change.trying(this.project));
		Files.writeString(this.project.resolve("pom.xml"), "<project><!-- total --></project>");
		assertEquals("0001", this.change.keepPrompt(this.project,
				new Change.Prompt(Instant.parse("2026-12-06T09:10:00Z"), "Fix the total.", "Fixed.")));
		assertNotEquals(version, Change.version(this.project), "Changed");
		assertEquals(new Change.Trying(next, next + "/0001", id + "/0002"), this.change.trying(this.project));
	}

	@Test
	public void aNewProjectCanNotSkip() throws Exception {
		this.change.prepare(this.project, false);
		this.writeRequirements("project", answer("business", "We bake cakes."), skipped("name"));
		assertNull(this.change.takeRequirements(this.project));
	}

	@Test
	public void noChangeWithoutQuestions() throws Exception {
		Change noQuestions = new Change(new Questions(this.folder.resolve("missing.json").toString(), this.home),
				Person.of("jsmith", "Jo Smith", "assistant"), this.provider::get, Clock.systemUTC());
		noQuestions.prepare(this.project, false);
		assertEquals(Change.Status.QUESTIONS_UNAVAILABLE, noQuestions.start(this.project, false));
		assertEquals(new Change.View("new", null), noQuestions.view(this.project));
	}

	private Path changeFile(String name) throws Exception {
		String id = this.change.view(this.project).id();
		return this.project.resolve("changes").resolve(id).resolve(name);
	}

	private static String answer(String id, String answer) {
		return "{ \"id\": \"" + id + "\", \"question\": \"Asked\", \"answer\": \"" + answer + "\" }";
	}

	private static String skipped(String id) {
		return "{ \"id\": \"" + id + "\", \"question\": \"Asked\", \"skipped\": true }";
	}

	private void writeRequirements(String set, String... answers) throws Exception {
		Files.writeString(this.changeFile("requirements.json"), "{ \"version\": 1, \"set\": \"" + set
				+ "\", \"summary\": \"Cake orders.\", \"answers\": [ " + String.join(", ", answers) + " ] }");
	}

	private void release(String branch) throws Exception {
		this.git("switch", "--quiet", "main");
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "merge", "--quiet", "--no-ff",
				"--message", "Release", branch);
	}

	private static List<String> distinct(List<String> lines) {
		return lines.stream().distinct().toList();
	}

	private List<String> git(String... arguments) throws IOException, InterruptedException {
		List<String> command = new ArrayList<>(List.of("git"));
		command.addAll(List.of(arguments));
		ProcessBuilder builder = new ProcessBuilder(command).directory(this.project.toFile()).redirectErrorStream(true);
		builder.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
		builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
		Process process = builder.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		process.waitFor(30, TimeUnit.SECONDS);
		assertEquals(0, process.exitValue(), output);
		return output.lines().toList();
	}

}
