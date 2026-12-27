package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the {@link Release} run, with Git itself, in a project of the test's
 * own, and stand ins for the AI and for OfficeBuild's <code>check</code>.
 *
 * @author Daniel Sagenschneider
 */
public class ReleaseTest {

	private static final String ID = "2026-12-05T10-15-00Z";

	/**
	 * The seed users: a customer and an administrator.
	 */
	private static final String SEED_USERS = """
			{
			  "alice": { "password": "try-it-locally", "groups": [ "customer" ] },
			  "bob": { "password": "try-it-locally", "groups": [ "customer" ] },
			  "boss": { "password": "try-it-locally", "groups": [ "admin", "customer" ] }
			}
			""";

	/**
	 * An endpoint of the API.
	 */
	private static final String ORDERS_API = "app/src/main/resources/officefloor/rest/api/orders.GET.yml";

	/**
	 * A security report with no endpoint to attack, finding nothing.
	 */
	private static final String NOT_FIXED_REPORT = """
			{
			  "version": 1,
			  "attacks": [],
			  "findings": [
			    { "issue": "Orders were open to all.", "where": "GET /api/orders", "fixed": false, "severity": "high" },
			    { "issue": "No limit on the page size.", "where": "GET /api/orders", "fixed": false, "severity": "low" }
			  ]
			}
			""";

	/**
	 * Requests the application answered for {@link #ATTACKED}, as OfficeBuild
	 * records them.
	 */
	private static final String ATTACK_MADE = """
			{"time":"2026-12-07T10:15:00Z","method":"GET","path":"/api/orders","status":401}
			{"time":"2026-12-07T10:15:01Z","method":"POST","path":"/api/auth/login","status":200}
			{"time":"2026-12-07T10:15:02Z","method":"GET","path":"/api/orders","status":200,"user":"alice","groups":["customer"]}
			{"time":"2026-12-07T10:15:03Z","method":"GET","path":"/api/orders","status":200,"user":"boss","groups":["admin","customer"]}
			""";

	/**
	 * File of the requests the application answered.
	 */
	private static final String REQUESTS = Release.WORK_FOLDER + "/" + Release.REQUESTS_FILE;

	private static final String NOTHING_FOUND = "{ \"version\": 1, \"attacks\": [], \"findings\": [] }";

	/**
	 * A security report attacking the orders signed out and as each role, with
	 * one finding fixed, and one below the severity followed up left.
	 */
	private static final String ATTACKED = """
			{
			  "version": 1,
			  "attacks": [
			    { "endpoint": "GET /api/orders", "as": "signed_out", "tried": "Read the orders", "outcome": "refused" },
			    { "endpoint": "GET /api/orders", "as": "alice", "tried": "Read bob's orders", "outcome": "issue" },
			    { "endpoint": "GET /api/orders", "as": "boss", "tried": "Huge page size", "outcome": "allowed" }
			  ],
			  "findings": [
			    { "issue": "Orders were open to all.", "where": "GET /api/orders", "severity": "high", "fixed": true,
			      "test": "tests/security.spec.ts" },
			    { "issue": "No limit on the page size.", "where": "GET /api/orders", "severity": "low", "fixed": false }
			  ]
			}
			""";

	private static final String PROJECT = "cake-orders";

	@TempDir
	Path folder;

	@TempDir
	Path home;

	private Path project;

	/**
	 * Instructions the AI was given.
	 */
	private final List<String> instructions = new ArrayList<>();

	/**
	 * Times the conversation of advice was ended.
	 */
	private final java.util.concurrent.atomic.AtomicInteger adviceEnded = new java.util.concurrent.atomic.AtomicInteger();

	/**
	 * Does each turn of the AI, from its instruction.
	 */
	private Function<String, Release.Turn> ai;

	/**
	 * Told what the AI does in the turn under way.
	 */
	private Release.Activity activity;

	/**
	 * What the page was shown each time OfficeAssistant checked.
	 */
	private final List<Release.View> shownWhileChecking = new ArrayList<>();

	/**
	 * What is being done, as the page was shown it, each time the application
	 * was started to be attacked.
	 */
	private final List<String> shownWhileStarting = new ArrayList<>();

	/**
	 * Whether <code>check</code> passes.
	 */
	private boolean checks = true;

	/**
	 * Whether the quality of the code passes, when checked.
	 */
	private boolean quality = true;

	private final AtomicInteger checked = new AtomicInteger();

	/**
	 * Whether each check checked the quality of the code.
	 */
	private final List<Boolean> qualities = new ArrayList<>();

	/**
	 * Commit each check measured the change since.
	 */
	private final List<String> since = new ArrayList<>();

	/**
	 * What the security tools answer, with the quality.
	 */
	private Map<String, Object> securityTools = Map.of("status", "scanned", "findings", List.of());

	/**
	 * How much of the change the tests ran, as <code>check</code> answers it.
	 */
	private Map<String, Object> coverage = Map.of("status", "measured", "backEnd", Map.of("lines", 10, "covered", 8),
			"frontEnd", Map.of("lines", 4, "covered", 1));

	/**
	 * What checking the tests against the code before the change answers.
	 */
	private String before = Release.CHECK_FAILED;

	/**
	 * Checks still to fail, as a test hiccupping, before checking as it is.
	 */
	private int hiccups = 0;

	/**
	 * Commits the tests were checked against.
	 */
	private final List<String> checkedBefore = new ArrayList<>();

	/**
	 * Each check of the migrations: the commit that is live, then the level
	 * of the database given.
	 */
	private final List<String> schemaChecks = new java.util.concurrent.CopyOnWriteArrayList<>();

	/**
	 * What each check of the migrations answers, else checked.
	 */
	private final List<Release.Schema> schemas = new java.util.concurrent.CopyOnWriteArrayList<>();

	private final AtomicInteger after = new AtomicInteger();

	/**
	 * Times the AI's turn was ended, as the person cancelled.
	 */
	private final AtomicInteger aiCancelled = new AtomicInteger();

	/**
	 * Runs captured, so a test chooses when they run.
	 */
	private final List<Runnable> captured = new ArrayList<>();

	/**
	 * What the MCP server served, each time: <code>true</code> for releasing.
	 */
	private final List<Boolean> served = new ArrayList<>();

	/**
	 * How often the application was started for the AI to attack it.
	 */
	private final java.util.concurrent.atomic.AtomicInteger ran = new java.util.concurrent.atomic.AtomicInteger();

	private Release release;

	/**
	 * The application's <code>pom.xml</code>, naming it for OfficeBuild.
	 */
	private static class ProjectTestPlugin {
		static final String POM = "<build><plugins><plugin><groupId>net.officefloor.build</groupId>"
				+ "<artifactId>officebuild-maven-plugin</artifactId><configuration><application>shop</application>"
				+ "</configuration></plugin></plugins></build>";
	}

	@BeforeEach
	public void setUp() throws Exception {
		Path questions = this.folder.resolve("questions.json");
		Files.writeString(questions, QuestionsTest.QUESTIONS);
		Change change = new Change(new Questions(questions.toString(), this.home),
				Person.of("jsmith", "Jo Smith", "assistant"), () -> "claude", Clock.systemUTC());

		// A project, as seeded from the template
		this.project = this.folder.resolve(PROJECT);
		Files.createDirectories(this.project.resolve("changes"));
		Files.createDirectories(this.project.resolve("tests"));
		Files.createDirectories(this.project.resolve("seed"));
		Files.writeString(this.project.resolve("pom.xml"), "<project/>\n");
		Files.writeString(this.project.resolve("AGENTS.md"), "# Guide\n\n" + Change.SECTION_START
				+ "\n## This change\n\nWritten when each change starts.\n" + Change.SECTION_END + "\n");
		Files.writeString(this.project.resolve("changes/README.md"), "Each change's history.\n");
		Files.writeString(this.project.resolve("tests/greeting.spec.ts"), "greeting\n");
		Files.writeString(this.project.resolve("seed/README.md"), "Seed data.\n");
		Files.createDirectories(this.project.resolve("seed/users"));
		Files.writeString(this.project.resolve("seed/users/customers.json"), SEED_USERS);
		Files.writeString(this.project.resolve(".gitignore"), "target/\n");
		this.git("init", "--quiet", "--initial-branch=main");
		this.commit("Set up");

		// Its change, with its requirements, and a prompt prototyping it
		this.git("switch", "--quiet", "--create", "change/" + ID);
		Path changeFolder = this.project.resolve("changes").resolve(ID);
		Files.createDirectories(changeFolder);
		Files.writeString(changeFolder.resolve("requirements.json"), "{ \"version\": 1 }\n");
		this.commit("Write the requirements");
		Files.writeString(this.project.resolve("pom.xml"), "<project><!-- orders --></project>\n");
		Files.writeString(this.project.resolve("Draft.java"), "tried and dropped\n");
		Files.writeString(changeFolder.resolve("0001.json"), "{ \"version\": 1 }\n");
		this.commit("Prompt 0001");
		Files.delete(this.project.resolve("Draft.java"));
		Files.writeString(this.project.resolve("seed/orders.json"), "[]\n");
		Files.writeString(changeFolder.resolve("0002.json"), "{ \"version\": 1 }\n");
		this.commit("Prompt 0002");
		// What the person did while trying it, not yet committed
		Files.writeString(changeFolder.resolve("0002.usage.jsonl"), "{\"usage\":\"page\"}\n");

		this.release = this.release();
	}

	/**
	 * Obtains a {@link Release}, as OfficeAssistant makes one each time it starts.
	 */
	private Release release() {
		return this.release(ReleaseSettings.DEFAULT);
	}

	/**
	 * Obtains a {@link Release} tuned as OfficeBootstrap's configuration gives.
	 */
	private Release release(ReleaseSettings settings) {
		Release.Ai standIn = new Release.Ai() {

			@Override
			public Release.Turn turn(String project, String instruction) {
				assertEquals(PROJECT, project);
				ReleaseTest.this.instructions.add(instruction);
				return ReleaseTest.this.ai.apply(instruction);
			}

			@Override
			public Release.Turn turn(String project, String instruction, Release.Activity activity) {
				ReleaseTest.this.activity = activity;
				return this.turn(project, instruction);
			}

			@Override
			public void cancel() {
				ReleaseTest.this.aiCancelled.incrementAndGet();
			}

			@Override
			public void endAdvice() {
				ReleaseTest.this.adviceEnded.incrementAndGet();
			}
		};
		Release.Checker checker = new Release.Checker() {

			@Override
			public Release.Checked check(boolean isQuality, String since) {
				ReleaseTest.this.shownWhileChecking.add(ReleaseTest.this.release.view(ReleaseTest.this.project, PROJECT));
				ReleaseTest.this.checked.incrementAndGet();
				ReleaseTest.this.qualities.add(isQuality);
				ReleaseTest.this.since.add(since);
				if (ReleaseTest.this.hiccups > 0) {
					ReleaseTest.this.hiccups--;
					return Release.Checked.of(Release.CHECK_FAILED);
				}
				if (!ReleaseTest.this.checks) {
					return Release.Checked.of(Release.CHECK_FAILED);
				}
				if (isQuality && !ReleaseTest.this.quality) {
					return Release.Checked.of(Release.QUALITY_FAILED);
				}
				return new Release.Checked(Release.CHECKED, (since == null) ? null : ReleaseTest.this.coverage,
						isQuality ? ReleaseTest.this.securityTools : null);
			}

			@Override
			public String checkBefore(String before) {
				ReleaseTest.this.checkedBefore.add(before);
				return ReleaseTest.this.before;
			}

			@Override
			public Release.Schema checkSchema(Path folder, String live, Path history) {
				assertEquals(ReleaseTest.this.project, folder);
				try {
					ReleaseTest.this.schemaChecks.add(live + " " + Files.readString(history).strip());
				} catch (IOException ex) {
					throw new RuntimeException(ex);
				}
				return ReleaseTest.this.schemas.isEmpty() ? new Release.Schema(Release.CHECKED, null)
						: ReleaseTest.this.schemas.remove(0);
			}
		};
		Release release = new Release(Person.of("jsmith", "Jo Smith", "assistant"), settings, () -> "claude",
				standIn, checker, new Release.Tools() {

					@Override
					public void serve(Path folder, boolean isReleasing) {
						assertEquals(ReleaseTest.this.project, folder);
						ReleaseTest.this.served.add(isReleasing);
					}

					@Override
					public void run(Path folder) {
						assertEquals(ReleaseTest.this.project, folder);
						ReleaseTest.this.shownWhileStarting
								.add(ReleaseTest.this.release.view(ReleaseTest.this.project, PROJECT).doing());
						ReleaseTest.this.ran.incrementAndGet();
					}
				}, this.after::incrementAndGet, this.captured::add);
		release.busyWait(Duration.ofMillis(10));
		release.following(Duration.ofMillis(1), Duration.ZERO);
		return release;
	}

	@Test
	public void showsWhatIsBeingDone() throws Exception {
		List<Release.View> shown = new ArrayList<>();
		this.ai = (instruction) -> {
			assertTrue(instruction.contains(Release.NARRATE), "Asked to say what it does: " + instruction);
			shown.add(this.release.view(this.project, PROJECT));
			this.activity.said("I am writing a test of the orders.");
			shown.add(this.release.view(this.project, PROJECT));
			this.activity.tool("build");
			shown.add(this.release.view(this.project, PROJECT));
			this.write("tests/orders.spec.ts", "orders\n");
			return new Release.Turn(null, "Done.");
		};
		this.checks = false; // so it stays in the tests stage, each try shown afresh
		this.releaseAll();

		// The AI working, what it said, then the tool it started, each while running
		assertEquals(Arrays.asList(null, null, "build"), shown.subList(0, 3).stream().map(Release.View::doing).toList());
		assertEquals(List.of(List.of(), List.of("I am writing a test of the orders."),
				List.of("I am writing a test of the orders.")), shown.subList(0, 3).stream().map(Release.View::said).toList());
		assertTrue(shown.stream().allMatch((view) -> view.seconds() >= 0));
		// The stage's time takes in all its tries, and the run's all its stages
		assertTrue(shown.stream()
				.allMatch((view) -> (view.runSeconds() >= view.stageSeconds()) && (view.stageSeconds() >= view.seconds())));

		// OfficeAssistant checking what the AI did
		assertEquals(Release.CHECKING, this.shownWhileChecking.get(0).doing());
		// Said once, as the turn's end only repeats what it last said
		assertEquals(List.of("I am writing a test of the orders."), this.shownWhileChecking.get(0).said());

		// Each try shown afresh, with all said in the run kept, in order
		assertEquals(2, shown.get(3).attempt());
		assertNull(shown.get(3).doing());
		assertEquals(List.of("I am writing a test of the orders."), shown.get(3).said());

		// Once ended, nothing is being done, and all that was said is still there to show
		Release.View ended = this.release.view(this.project, PROJECT);
		assertEquals("went_back", ended.outcome());
		assertEquals(Arrays.asList(null, 0L, 0L, 0L),
				Arrays.asList(ended.doing(), ended.seconds(), ended.stageSeconds(), ended.runSeconds()));
		assertEquals(List.of("I am writing a test of the orders.", "I am writing a test of the orders.",
				"I am writing a test of the orders."), ended.said());

		// A new run says only its own
		this.checks = true;
		this.release.start(this.project, PROJECT);
		assertEquals(List.of(), this.release.view(this.project, PROJECT).said());
	}

	@Test
	public void releasesCleanly() throws Exception {
		String prototype = this.git("rev-parse", "HEAD").get(0);
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				this.write("tests/orders.spec.ts", "orders\n");
			} else if (instruction.contains("the clean code stage")) {
				// The prototype's whole change, without its history, tests or seed
				String diff = this.read(".release/prototype.diff");
				assertTrue(diff.contains("+<project><!-- orders --></project>"), diff);
				assertFalse(diff.contains("Draft.java"), "Tried and dropped: " + diff);
				assertFalse(diff.contains("changes/"), diff);
				assertFalse(diff.contains("tests/"), diff);
				// Started from main, with the tests, seed and history as the tests stage left them
				assertEquals("<project/>\n", this.read("pom.xml"));
				assertEquals("orders\n", this.read("tests/orders.spec.ts"));
				assertEquals("[]\n", this.read("seed/orders.json"));
				assertEquals("{\"usage\":\"page\"}\n", this.read("changes/" + ID + "/0002.usage.jsonl"));
				assertTrue(this.read("AGENTS.md").contains("This change is `" + ID + "`, being released."));
				this.write("pom.xml", "<project><!-- orders, cleanly --></project>\n");
				this.write(ORDERS_API, "service: {}\n");
				this.write("changes/" + ID + "/release.json", "{ \"version\": 1, \"summary\": \"Cake orders.\" }");
			} else {
				assertFalse(Files.exists(this.project.resolve(REQUESTS)), "Emptied as the security stage starts");
				assertEquals(1, this.ran.get(), "Running, to be attacked");
				this.write(REQUESTS, ATTACK_MADE);
				this.write("changes/" + ID + "/security.json", ATTACKED);
				this.write("tests/security.spec.ts", "only their own orders\n");
			}
			return new Release.Turn(null, "Done.");
		};
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		assertEquals(1, this.captured.size());
		Release.View running = this.release.view(this.project, PROJECT);
		assertEquals("running", running.outcome());
		assertEquals("tests", running.stage());
		assertEquals(1, running.attempt());
		assertEquals(Release.Status.ALREADY_RELEASING, this.release.start(this.project, PROJECT));
		assertTrue(this.release.isRunning());
		this.runCaptured();

		// Made again cleanly, then waits for the person in final review, not yet attacked
		assertEquals(List.of(true, false), this.served, "Built with tests while releasing, then as prototyping");
		assertEquals(0, this.ran.get(), "Not yet attacked");
		assertEquals(2, this.instructions.size());
		assertEquals(Release.instruction(Release.Stage.TESTS, ID, null), this.instructions.get(0));
		assertEquals(Release.instruction(Release.Stage.CLEAN_CODE, ID, null), this.instructions.get(1));
		assertEquals(2, this.checked.get());
		assertEquals(List.of(false, true), this.qualities, "Quality from the clean code on");
		String main = this.git("rev-parse", "main").get(0);
		assertEquals(Arrays.asList(null, main), this.since, "Measured from the clean code on");
		assertEquals("""
				{
				  "version" : 1,
				  "coverage" : {
				    "status" : "measured",
				    "backEnd" : {
				      "lines" : 10,
				      "covered" : 8
				    },
				    "frontEnd" : {
				      "lines" : 4,
				      "covered" : 1
				    }
				  }
				}
				""", this.read("changes/" + ID + "/quality.json"), "Recorded for final review");
		assertEquals(List.of(main), this.checkedBefore, "The tests checked against the code before the change");
		assertEquals(1, this.after.get(), "The application started again, for the person to try");
		assertFalse(this.release.isRunning());
		Release.View review = this.release.view(this.project, PROJECT);
		assertEquals(new Release.View(review.run(), "review", 0, "ready", null, "Done."), review);

		// The tests on the change's branch, after what was tried was kept
		assertEquals(List.of("Write the tests of the change " + ID,
				"Keep what was tried of the change " + ID + " before its release", "Prompt 0002"),
				this.git("log", "-3", "--format=%s", "change/" + ID));
		assertEquals(List.of("tests"), this.trailers("-1", "change/" + ID));
		assertEquals(List.of("Jo Smith <jsmith-claude@officefloor>"),
				this.git("log", "-1", "--format=%an <%ae>", "change/" + ID));

		// Only the clean change on the release branch, holding none of the prototype's commits
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));
		assertEquals(List.of("Make the change " + ID + " again cleanly", "Release the change " + ID),
				this.git("log", "--format=%s", "main..HEAD"));
		assertEquals(List.of("clean_code"), this.trailers("main..HEAD"));
		assertEquals(ID, Change.releaseId(new Git(this.project)), "Its first commit names the change it releases");
		assertEquals(main, this.git("merge-base", "main", "HEAD").get(0));
		assertFalse(this.isAncestor(prototype, "HEAD"), "The prototype is not released");
		assertEquals("<project><!-- orders, cleanly --></project>\n", this.read("pom.xml"));
		assertFalse(Files.exists(this.project.resolve("Draft.java")));
		assertTrue(this.git("status", "--porcelain").isEmpty(), "Everything committed");
		assertTrue(this.git("ls-files", ".release").isEmpty(), "Its work is never committed");
		assertEquals(List.of(), this.git("diff", "--name-only", "--diff-filter=MD", "change/" + ID, "HEAD", "--", "tests"),
				"The tests as written");

		// Releasing, read from Git, trying the change's last prompt
		Change change = new Change(null, Person.of("jsmith", "Jo Smith", "assistant"), () -> "claude",
				Clock.systemUTC());
		assertEquals(new Change.View("releasing", ID), change.view(this.project));
		assertEquals(new Change.Trying(ID, ID + "/0002", null), change.trying(this.project));

		// In final review, a prompt is a fix, kept on the release branch
		assertEquals("0003", change.keepPrompt(this.project, new Change.Prompt(Instant.now(), "Kinder words.", "Done.")));
		assertEquals(List.of("Prompt 0003 of the change " + ID), this.git("log", "-1", "--format=%s"));
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));
		this.git("reset", "--quiet", "--hard", "HEAD~1");

		// Looks good, so attacked, then live
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		assertEquals("security", this.release.view(this.project, PROJECT).stage());
		assertEquals(Release.Status.ALREADY_RELEASING, this.release.start(this.project, PROJECT));
		this.runCaptured();
		assertFalse(Files.exists(this.project.resolve(REQUESTS)), "The requests are kept only for the security stage");
		assertEquals(List.of(true, false, true, false), this.served);
		assertEquals(1, this.ran.get(), "Started only for the attack");
		assertEquals(List.of(Release.STARTING), this.shownWhileStarting, "Shown starting it");
		assertEquals(3, this.instructions.size());
		assertEquals(Release.instruction(Release.Stage.SECURITY, ID, null), this.instructions.get(2));
		assertEquals(3, this.checked.get());
		assertEquals("""
				{
				  "version" : 1,
				  "findings" : [ ]
				}
				""", this.read("changes/" + ID + "/security-found.json"), "The tools ran, finding nothing");
		assertEquals(List.of(false, true, true), this.qualities);
		assertEquals(Arrays.asList(null, main, main), this.since);
		assertEquals(2, this.after.get(), "The application started again, as live");
		Release.View live = this.release.view(this.project, PROJECT);
		assertEquals(new Release.View(live.run(), "ready", 0, "live", null, "Done.", null, List.of("Done."), 0), live);

		// Live: the release branch merged into main, then removed
		assertEquals("main", this.git("branch", "--show-current").get(0));
		assertEquals(List.of("Go live with the change " + ID), this.git("log", "-1", "--format=%s"));
		assertEquals(List.of("Fix what the security check of the change " + ID + " found",
				"Make the change " + ID + " again cleanly", "Release the change " + ID),
				this.git("log", "--format=%s", main + "..HEAD^2"));
		assertEquals(List.of("security", "clean_code"), this.trailers(main + "..HEAD^2"));
		assertTrue(this.git("branch", "--list", Change.RELEASE_BRANCH).isEmpty());
		assertEquals("<project><!-- orders, cleanly --></project>\n", this.read("pom.xml"));
		assertTrue(this.git("status", "--porcelain").isEmpty(), "Everything committed");
		assertNull(Release.reached(new Git(this.project)));
	}

	@Test
	public void takesTheLockFilesAsThePrototypeLeftThem() throws Exception {
		// Lock files on main, then the prototype's tools change one and remove another
		this.git("switch", "--quiet", "main");
		this.write("web/pnpm-lock.yaml", "integrity: before\n");
		this.write("package-lock.json", "{}\n");
		this.commit("Lock files");
		this.git("switch", "--quiet", "change/" + ID);
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "merge", "--quiet", "--no-edit",
				"main");
		this.write("web/pnpm-lock.yaml", "integrity: republished\n");
		Files.delete(this.project.resolve("package-lock.json"));
		this.write("tests/pnpm-lock.yaml", "integrity: added\n");
		this.commit("Prompt 0003");

		this.ai = (instruction) -> {
			if (instruction.contains("the clean code stage")) {
				// Taken as the tools wrote them, so left out of what is made again
				String diff = this.read(".release/prototype.diff");
				assertTrue(diff.contains("+<project><!-- orders --></project>"), diff);
				assertFalse(diff.contains("lock"), diff);
				assertEquals("integrity: republished\n", this.read("web/pnpm-lock.yaml"));
				assertFalse(Files.exists(this.project.resolve("package-lock.json")), "Removed by the prototype");
				assertEquals("integrity: added\n", this.read("tests/pnpm-lock.yaml"));
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals("review", view.stage());
		assertEquals("ready", view.outcome());
		assertEquals(List.of(), this.git("diff", "change/" + ID, "HEAD", "--", "web/pnpm-lock.yaml",
				"package-lock.json"), "Committed with the change made again cleanly");
	}

	@Test
	public void measuresTheChange() throws Exception {
		// The prototype changed one line of the pom.xml, and the usage is not counted
		assertEquals(new Release.Size(2, ReleaseSettings.DEFAULT_WARN_LINES), this.release.size(new Git(this.project)));

		// What is not yet committed counts, but not the tests, seed, history or lock files
		this.write("Orders.java", "order\n".repeat(10));
		String many = "line\n".repeat(5000);
		this.write("tests/many.spec.ts", many);
		this.write("seed/many.json", many);
		this.write("changes/" + ID + "/many.json", many);
		this.write("web/pnpm-lock.yaml", many);
		this.write("package-lock.json", many);
		this.write(".release/prototype.diff", many);
		assertEquals(new Release.Size(12, ReleaseSettings.DEFAULT_WARN_LINES), this.release.size(new Git(this.project)));
		assertFalse(this.release.size(new Git(this.project)).isLarge());
	}

	@Test
	public void warnsOfALargeChange() throws Exception {
		this.write("Orders.java", "order\n".repeat((int) ReleaseSettings.DEFAULT_WARN_LINES));
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};

		// Warned first, so nothing starts
		Release.Size size = this.release.size(new Git(this.project));
		assertEquals(ReleaseSettings.DEFAULT_WARN_LINES + 2, size.lines());
		assertTrue(size.isLarge());
		assertEquals(Release.Status.LARGE_CHANGE, this.release.start(this.project, PROJECT, false));
		assertTrue(this.captured.isEmpty(), "Not started");
		assertFalse(this.release.isRunning());
		assertEquals("none", this.release.view(this.project, PROJECT).outcome());

		// Started once the person goes on
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT, true));
		this.runCaptured();
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void warnsAtTheSizeConfigured() throws Exception {
		this.release = this.release(new ReleaseSettings(10, ReleaseSettings.DEFAULT_FOLLOW_UP));
		this.write("Orders.java", "order\n".repeat(8));
		assertEquals(new Release.Size(10, 10), this.release.size(new Git(this.project)));
		assertEquals(Release.Status.LARGE_CHANGE, this.release.start(this.project, PROJECT, false));
	}

	@Test
	public void startsASmallChangeWithoutWarning() throws Exception {
		this.write("Orders.java", "order\n".repeat((int) ReleaseSettings.DEFAULT_WARN_LINES - 3));
		assertFalse(this.release.size(new Git(this.project)).isLarge());
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT, false));
	}

	@Test
	public void carriesOnALargeChangeWithoutWarningAgain() throws Exception {
		this.write("Orders.java", "order\n".repeat((int) ReleaseSettings.DEFAULT_WARN_LINES));
		AtomicBoolean signedIn = new AtomicBoolean(false);
		this.ai = (instruction) -> {
			if (!signedIn.get()) {
				return new Release.Turn("signed_out", null);
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT, true));
		this.runCaptured();
		assertEquals("paused", this.release.view(this.project, PROJECT).outcome());

		// Already warned when it started
		signedIn.set(true);
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT, false));
		this.runCaptured();
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void goesBackWhenNoTestsAreWritten() throws Exception {
		this.ai = (instruction) -> new Release.Turn(null, "I could not write any.");
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		this.runCaptured();

		// Three tries, each after the first naming why the last failed
		assertEquals(Release.TRIES, this.instructions.size());
		assertEquals(Release.instruction(Release.Stage.TESTS, ID, Release.NO_TESTS), this.instructions.get(1));
		assertTrue(this.instructions.get(2).endsWith("The last try failed: no_tests, no file in `tests` was added or"
				+ " changed, and `tests.json` gives no reason none is needed."), this.instructions.get(2));
		assertEquals(0, this.checked.get(), "Never checked without tests");
		assertEquals(List.of(true, false), this.served, "Prototyping again once gone back");
		assertEquals(new Release.View(1, "tests", 0, "went_back", Release.NO_TESTS, "I could not write any.", null,
				List.of("I could not write any.", "I could not write any.", "I could not write any."), 0),
				this.release.view(this.project, PROJECT));
		this.assertAsItWas();

		// Started again, so why it went back is still said, until the next release
		Release again = this.release();
		assertEquals(new Release.View(1, "tests", 0, "went_back", Release.NO_TESTS, "I could not write any.", null,
				List.of(), 0), again.view(this.project, PROJECT));
		assertTrue(java.nio.file.Files.isRegularFile(this.project.resolve(".git").resolve(Release.ENDED_FILE)));
		this.release = again;
		this.ai = (instruction) -> new Release.Turn(null, "Done.");
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		assertFalse(java.nio.file.Files.exists(this.project.resolve(".git").resolve(Release.ENDED_FILE)),
				"Forgotten as the next starts");
	}

	@Test
	public void goesBackWhenTheTestsTestNothingOfTheChange() throws Exception {
		this.before = Release.CHECKED;
		this.ai = (instruction) -> {
			this.write("tests/orders.spec.ts", "passes either way " + this.instructions.size() + "\n");
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(Release.TRIES, this.checkedBefore.size());
		assertTrue(this.instructions.get(1).endsWith("The last try failed: not_testing_change, every test passed"
				+ " against the code before the change, so none tests it."), this.instructions.get(1));
		assertEquals(new Release.View(1, "tests", 0, "went_back", Release.NOT_TESTING_CHANGE, "Done.", null, List.of("Done.", "Done.", "Done."), 0),
				this.release.view(this.project, PROJECT));
		this.assertAsItWas();
	}

	@Test
	public void releasesAChangeNeedingNoNewTest() throws Exception {
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				this.write("changes/" + ID + "/tests.json", "{ \"version\": 1, \"reason\": \"looks_only\" }");
			} else {
				this.passStage(instruction);
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		Release.View live = this.release.view(this.project, PROJECT);
		assertEquals("live", live.outcome());
		// Started again, it is still live, as the person last saw it
		Release.View again = this.release().view(this.project, PROJECT);
		assertEquals(List.of(live.run(), "live", live.stage()), List.of(again.run(), again.outcome(), again.stage()));
		assertEquals(2, this.checked.get(), "The tests already there still pass, the security stage changing nothing");
		assertTrue(this.checkedBefore.isEmpty(), "No new test to check");
		assertEquals("{ \"version\": 1, \"reason\": \"looks_only\" }", this.read("changes/" + ID + "/tests.json"),
				"Kept with the change");
	}

	@Test
	public void checksNotAgainWhenTheSecurityStageChangesNoCode() throws Exception {
		this.passStages();
		this.releaseAll();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		// Its report is only in the change's folder, so the code is as clean code checked it
		assertEquals(List.of(false, true), this.qualities, "Checked in the tests stage, then by clean code");
		assertTrue(this.read("changes/" + ID + "/quality.json").contains("measured"), "Measured all the same");
	}

	@Test
	public void checksAgainWhenTheSecurityStageFixesTheCode() throws Exception {
		this.ai = (instruction) -> {
			this.passStage(instruction);
			if (instruction.contains("the security stage")) {
				this.write("src/orders.ts", "orders, made safe\n");
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(List.of(false, true, true), this.qualities, "Its fix is checked");
	}

	@Test
	public void pausesAsOfficeAssistantItselfFailedWhenTheTestsCanNotRunBefore() throws Exception {
		this.before = Release.NOT_CHECKED;
		this.ai = (instruction) -> {
			if (!instruction.contains("Office Assistant itself failed")) {
				this.write("tests/orders.spec.ts", "orders\n");
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(1, this.checkedBefore.size(), "Not tried again, as the AI can not mend it");
		assertEquals("Release the change " + ID + ": Office Assistant itself failed checking the tests stage, as the"
				+ " tests could not be run against the code before the change. This is a fault in Office Assistant, not"
				+ " in the change, so changing the code can not mend it. Change no file. Look into it as far as you"
				+ " can without changing anything, then tell the person, in two or three plain sentences, what went"
				+ " wrong, that it is not their change, and that a newer Office Assistant may mend it.",
				this.instructions.get(1));
		assertEquals(new Release.View(1, "tests", 1, "paused", Release.OFFICEASSISTANT_FAULT, "Done.", null,
				List.of("Done.", "Done."), 0), this.release.view(this.project, PROJECT));
		assertEquals("orders\n", this.read("tests/orders.spec.ts"), "The tests written are kept");

		// Started again, newer, so Try again carries on from the tests
		this.before = Release.CHECK_FAILED;
		this.release = this.release();
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertTrue(this.instructions.stream().anyMatch((instruction) -> instruction.contains("the tests stage")
				&& instruction.contains(Release.CARRY_ON)), "Carries on from the tests");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void faultsAreOnlyOfficeAssistantsOwn() {
		assertTrue(Release.isFault(Release.Stage.TESTS, Release.NOT_CHECKED));
		for (Release.Stage stage : List.of(Release.Stage.CLEAN_CODE, Release.Stage.SECURITY, Release.Stage.REVIEW,
				Release.Stage.GOING_LIVE)) {
			assertTrue(Release.isFault(stage, Release.SCHEMA_PATH_DIFFERS), stage.id());
		}
		assertFalse(Release.isFault(Release.Stage.TESTS, Release.NOT_TESTING_CHANGE));
		assertFalse(Release.isFault(Release.Stage.CLEAN_CODE, Release.MIGRATION_CHANGED));
		assertFalse(Release.isFault(Release.Stage.GOING_LIVE, Release.SCHEMA_NOT_CHECKED));
	}

	@Test
	public void goesBackWhenTheCleanCodeChangesTheTests() throws Exception {
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				this.write("tests/orders.spec.ts", "orders\n");
			} else {
				assertEquals("orders\n", this.read("tests/orders.spec.ts"), "Each try starts with the tests as written");
				this.write("tests/orders.spec.ts", "weakened\n");
				this.write("changes/" + ID + "/release.json", "{ \"version\": 1, \"summary\": \"Cake orders.\" }");
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(1 + Release.TRIES, this.instructions.size());
		assertTrue(this.instructions.get(3).contains("The last try failed: tests_changed"), this.instructions.get(3));
		assertEquals(1, this.checked.get(), "Only the tests stage checked");
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals("went_back", view.outcome());
		assertEquals("clean_code", view.stage());
		assertEquals(Release.TESTS_CHANGED, view.status());
		this.assertAsItWas();
	}

	@Test
	public void goesBackWhenTheStoreLosesAFieldThatIsLive() throws Exception {
		this.releasedStore();
		// The prototype renamed a field that is live
		this.prototypeStore("{ \"order-1\": { \"status\": \"paid\", \"amount\": \"12.50\" } }\n");
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(1 + Release.TRIES, this.instructions.size());
		assertTrue(this.instructions.get(2).contains("The last try failed: store_shape_changed, a field or key of an"
				+ " entry in `seed/store` on `main`, which is live, is gone from the seed data"), this.instructions.get(2));
		assertEquals(1, this.checked.get(), "Only the tests stage checked");
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals("went_back", view.outcome());
		assertEquals("clean_code", view.stage());
		assertEquals(Release.STORE_SHAPE_CHANGED, view.status());
		this.assertAsItWas();
	}

	@Test
	public void releasesOnceTheStoreKeepsWhatIsLive() throws Exception {
		this.releasedStore();
		this.prototypeStore("{ \"order-1\": { \"status\": \"paid\", \"amount\": \"12.50\" } }\n");
		String kept = "{ \"order-1\": { \"status\": \"paid\", \"total\": \"12.50\", \"delivery\": \"express\" },"
				+ " \"order-2\": { \"status\": \"new\", \"total\": \"8.00\" }, \"customer-1\": { \"name\": \"Jo\" } }\n";
		this.ai = (instruction) -> {
			if (instruction.contains("store_shape_changed")) {
				// Put back, adding a field and keys
				this.write("seed/store/data.json", kept);
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(kept, this.git("show", "main:seed/store/data.json").stream().reduce((a, b) -> a + "\n" + b)
				.orElse("") + "\n", "Released as put back");
	}

	@Test
	public void theSecurityStageMayNotLoseAFieldThatIsLive() throws Exception {
		this.releasedStore();
		this.ai = (instruction) -> {
			this.passStage(instruction);
			if (instruction.contains("the security stage")) {
				// Fixing what it found, it drops a field that is live
				this.write("seed/store/data.json", "{ \"order-1\": { \"status\": \"paid\" } }\n");
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("security", "went_back", Release.STORE_SHAPE_CHANGED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		String last = this.instructions.get(this.instructions.size() - 1);
		assertTrue(last.contains("the security stage") && last.contains("The last try failed: store_shape_changed"),
				last);
		this.assertTakenBack();
	}

	@Test
	public void theSecurityStagePutsBackAFieldThatIsLive() throws Exception {
		this.releasedStore();
		this.ai = (instruction) -> {
			this.passStage(instruction);
			if (instruction.contains("the security stage") && !instruction.contains("store_shape_changed")) {
				this.write("seed/store/data.json", "{ \"order-1\": { \"status\": \"paid\" } }\n");
			} else if (instruction.contains("store_shape_changed")) {
				this.write("seed/store/data.json", "{ \"order-1\": { \"status\": \"paid\", \"total\": \"12.50\" } }\n");
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void goesBackWhenAFixLosesAFieldThatIsLive() throws Exception {
		this.releasedStore();
		this.ready();
		int asked = this.instructions.size();
		this.fix("seed/store/data.json", "{ \"order-1\": { \"status\": \"paid\", \"amount\": \"12.50\" } }\n",
				"0003");
		this.release.review(this.project, PROJECT);
		this.runCaptured();
		Release.View back = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "went_back", Release.STORE_SHAPE_CHANGED),
				Arrays.asList(back.stage(), back.outcome(), back.status()));
		assertEquals(asked, this.instructions.size(), "Got right while prototyping, so the AI is not asked");
		this.assertTakenBack();
		assertTrue(this.read("seed/store/data.json").contains("amount"), "The fix is kept");
	}

	private static final String V1 = "V1__create_order.sql";

	private static final String V2 = "V2__add_order_total.sql";

	private static final String MIGRATION_V1 = "CREATE TABLE orders (id UUID PRIMARY KEY, status TEXT);\n";

	private static final String MIGRATION_V2 = "ALTER TABLE orders ADD COLUMN total NUMERIC(10, 2);\n";

	/**
	 * Puts the database's first migration on <code>main</code>, as gone live,
	 * with the change started from it.
	 *
	 * @return Commit that went live.
	 */
	private String releasedDatabase() throws Exception {
		boolean changed = !this.git("status", "--porcelain").isEmpty();
		if (changed) {
			this.git("stash", "--include-untracked", "--quiet");
		}
		this.git("switch", "--quiet", "main");
		this.write(Release.MIGRATIONS + "/" + V1, MIGRATION_V1);
		this.write(Release.LIVE_FILE, "{\"version\":1,\"address\":\"https://shop.example.com\",\"applied\":[{\"version\":\"1\",\"script\":\""
				+ V1 + "\"}]}\n");
		this.git("add", Release.MIGRATIONS, Release.LIVE_FILE);
		this.commit("Go live with the change 2026-12-01T08-00-00Z\n\n" + Release.TRAILER + ": going_live");
		String live = this.git("rev-parse", "HEAD").get(0);
		this.git("switch", "--quiet", "change/" + ID);
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "rebase", "--quiet", "main");
		if (changed) {
			this.git("stash", "pop", "--quiet");
		}
		return live;
	}

	/**
	 * Stands in for AWS with the database that is live at the first migration,
	 * as read from its history.
	 */
	private StandInLive liveDatabase() {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.applied = List.of(migration("1", V1, null));
		this.release.live(live);
		return live;
	}

	/**
	 * A migration applied, as the history reads it, in a fixed order.
	 */
	private static Map<String, Object> migration(String version, String script, Integer checksum) {
		Map<String, Object> migration = new java.util.LinkedHashMap<>();
		migration.put("version", version);
		migration.put("script", script);
		if (checksum != null) {
			migration.put("checksum", checksum);
		}
		return migration;
	}

	/**
	 * Adds a migration while prototyping.
	 */
	private void prototypeMigration(String file, String content) throws Exception {
		this.write(Release.MIGRATIONS + "/" + file, content);
		this.commitOnly(Release.MIGRATIONS, "Prompt 0003");
		this.madeAgain.put(Release.MIGRATIONS + "/" + file, content);
	}

	/**
	 * Files the AI writes as it makes the change again in the clean code stage,
	 * an empty one being removed.
	 */
	private final Map<String, String> madeAgain = new java.util.LinkedHashMap<>();

	private void passStages() {
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
	}

	@Test
	public void checksTheMigrationsAgainstWhatIsLive() throws Exception {
		this.liveDatabase();
		String live = this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		this.passStages();
		this.releaseAll();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());

		// In the clean code and security stages, then again going live, from what AWS holds
		String level = live + " {\"version\":1,\"status\":\"live\",\"applied\":[{\"version\":\"1\",\"script\":\"" + V1
				+ "\"}]}";
		assertEquals(List.of(level, level, level), this.schemaChecks);
		assertEquals(MIGRATION_V2, this.git("show", "main:" + Release.MIGRATIONS + "/" + V2).get(0) + "\n");
	}

	@Test
	public void notCheckedWhileNothingIsLive() throws Exception {
		this.prototypeMigration(V1, MIGRATION_V1);
		this.passStages();
		this.releaseAll();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(List.of(), this.schemaChecks);
	}

	@Test
	public void notCheckedWhileAwsHasNoDatabase() throws Exception {
		// Live before, as main says, but AWS has no database, such as once removed from AWS
		StandInLive live = this.liveDatabase();
		live.applied = null;
		this.releasedDatabase();
		this.prototypeMigration(V1, "CREATE TABLE orders (id UUID PRIMARY KEY, state TEXT);\n");
		this.passStages();
		this.releaseAll();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(List.of(), this.schemaChecks);
	}

	@Test
	public void checkedFromAwsWithoutAnAddress() throws Exception {
		// Gone live without an address, so live.json is no guide, but AWS is
		this.liveDatabase();
		this.releasedDatabase();
		this.git("switch", "--quiet", "main");
		this.git("rm", "--quiet", Release.LIVE_FILE);
		this.commit("Live without an address");
		this.git("switch", "--quiet", "change/" + ID);
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "rebase", "--quiet", "main");
		this.prototypeMigration(V1, "CREATE TABLE orders (id UUID PRIMARY KEY, state TEXT);\n");
		this.passStages();
		this.releaseAll();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("clean_code", "went_back", Release.MIGRATION_CHANGED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
	}

	@Test
	public void readsWhatIsLiveAsTheReleaseStarts() throws Exception {
		StandInLive live = this.liveDatabase();
		this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		String[] told = new String[1];
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage") && (told[0] == null)) {
				try {
					told[0] = Files.readString(this.project.resolve(Release.WORK_FOLDER).resolve(Release.HISTORY_FILE));
				} catch (IOException ex) {
					throw new RuntimeException(ex);
				}
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("{\"version\":1,\"status\":\"live\",\"applied\":[{\"version\":\"1\",\"script\":\"" + V1 + "\"}]}",
				told[0].strip(), "Read before the tests are written");
		assertEquals(1, live.historyReads.get());
	}

	@Test
	public void signsInToAwsBeforeTheFirstRelease() throws Exception {
		StandInLive live = new StandInLive();
		live.connected = false;
		this.release.live(live);
		this.passStages();
		assertEquals(Release.Status.NOT_CONNECTED, this.release.start(this.project, PROJECT));
		assertEquals(1, live.connects.get(), "AWS's sign in opened");
		assertEquals(List.of(), this.instructions, "Nothing started");
	}

	@Test
	public void notReadFromAwsIsNotChecked() throws Exception {
		StandInLive live = this.liveDatabase();
		live.historyFailed = true;
		this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		this.passStages();
		this.releaseAll();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("clean_code", "went_back", Release.SCHEMA_NOT_CHECKED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertTrue(this.instructions.get(2).endsWith("could not be read from AWS."), this.instructions.get(2));
		assertEquals(List.of(), this.schemaChecks);
	}

	@Test
	public void goesBackWhenAFixChangesAMigrationThatIsLive() throws Exception {
		this.liveDatabase();
		this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		this.ready();
		this.fix(Release.MIGRATIONS + "/" + V1, "CREATE TABLE orders (id UUID PRIMARY KEY, state TEXT);\n", "0004");
		this.release.review(this.project, PROJECT);
		this.runCaptured();
		Release.View back = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "went_back", Release.MIGRATION_CHANGED),
				Arrays.asList(back.stage(), back.outcome(), back.status()));
		this.assertTakenBack();
	}

	@Test
	public void goesBackWhenAMigrationThatIsLiveIsRemoved() throws Exception {
		this.liveDatabase();
		this.releasedDatabase();
		this.git("rm", "--quiet", "-r", Release.MIGRATIONS);
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "--quiet", "--message",
				"Prompt 0003");
		this.madeAgain.put(Release.MIGRATIONS + "/" + V1, "");
		this.passStages();
		this.releaseAll();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("clean_code", "went_back", Release.MIGRATION_MISSING),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertTrue(this.instructions.get(2).endsWith("Migration " + V1 + " is gone."), this.instructions.get(2));
		assertEquals(List.of(), this.schemaChecks, "Found from main, so OfficeBuild is not asked");
	}

	@Test
	public void goesBackWhenAMigrationThatIsLiveIsChanged() throws Exception {
		this.liveDatabase();
		this.releasedDatabase();
		this.prototypeMigration(V1, "CREATE TABLE orders (id UUID PRIMARY KEY, state TEXT);\n");
		this.passStages();
		this.releaseAll();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("clean_code", "went_back", Release.MIGRATION_CHANGED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertTrue(this.instructions.get(2).contains("The last try failed: migration_changed, a migration already"
				+ " applied to the database that is live was changed."), this.instructions.get(2));
		assertTrue(this.instructions.get(2).endsWith("Migration " + V1 + " was changed."), this.instructions.get(2));
		assertEquals(List.of(), this.schemaChecks, "Found from main, so OfficeBuild is not asked");
		this.assertAsItWas();
	}

	@Test
	public void releasedAgainAfterAMigrationThatIsLiveWasChanged() throws Exception {
		this.liveDatabase();
		this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		this.madeAgain.put(Release.MIGRATIONS + "/" + V1, "CREATE TABLE orders (id UUID PRIMARY KEY, state TEXT);\n");
		this.passStages();
		this.releaseAll();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("clean_code", "went_back", Release.MIGRATION_CHANGED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));

		// Made again cleanly as it was, so it goes live
		this.madeAgain.put(Release.MIGRATIONS + "/" + V1, MIGRATION_V1);
		this.releaseAll();
		view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("ready", "live", null), Arrays.asList(view.stage(), view.outcome(), view.status()));
	}

	@Test
	public void goesBackWhenRemovedTooSoon() throws Exception {
		this.liveDatabase();
		this.releasedDatabase();
		this.prototypeMigration(V2, "ALTER TABLE orders DROP COLUMN status;\n");
		String message = "After migration " + V2 + ", the code that is live no longer matches the database.";
		for (int i = 0; i < Release.TRIES; i++) {
			this.schemas.add(new Release.Schema(Release.SCHEMA_CLEANED_TOO_SOON, message));
		}
		this.passStages();
		this.releaseAll();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("clean_code", "went_back", Release.SCHEMA_CLEANED_TOO_SOON),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertTrue(this.instructions.get(2).contains("The last try failed: schema_cleaned_too_soon, after a migration,"
				+ " the code that is live no longer matches the database"), this.instructions.get(2));
		assertTrue(this.instructions.get(2).endsWith(message), this.instructions.get(2));
		assertEquals(Release.TRIES, this.schemaChecks.size());
		this.assertAsItWas();
	}

	@Test
	public void notCheckedIsATry() throws Exception {
		this.liveDatabase();
		this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		this.schemas.add(new Release.Schema("not_checked", "The code that is live could not be built"));
		this.passStages();
		this.releaseAll();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertTrue(this.instructions.get(2).contains("The last try failed: schema_not_checked"), this.instructions.get(2));
	}

	@Test
	public void historyReadIsTheLevel() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		Map<String, Object> applied1 = new java.util.LinkedHashMap<>();
		applied1.put("version", "1");
		applied1.put("script", V1);
		applied1.put("checksum", 7);
		live.applied = List.of(applied1);
		this.release.live(live);
		String commit = this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());

		// Read as the release started, under the release branch, then after the run
		assertEquals(3, live.historyReads.get());
		String applied = "[{\"version\":\"1\",\"script\":\"" + V1 + "\",\"checksum\":7}]";
		assertEquals(commit + " {\"version\":1,\"status\":\"live\",\"applied\":" + applied + "}",
				this.schemaChecks.get(this.schemaChecks.size() - 1));
		// Kept on main for prototyping, with where it is live
		String kept = this.git("show", "main:" + Release.LIVE_FILE).get(0);
		assertTrue(kept.endsWith(",\"applied\":" + applied + "}"), kept);
	}

	@Test
	public void checkedAgainUnderTheReleaseBranch() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.applied = List.of(Map.of("version", "1", "script", V1));
		this.release.live(live);
		this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		this.ready();
		// The security stage passes, then another computer released since, so what
		// is applied no longer allows it
		this.schemas.add(new Release.Schema(Release.CHECKED, null));
		this.schemas.add(new Release.Schema(Release.MIGRATION_OUT_OF_ORDER, "Migration " + V2 + " is older."));
		String main = this.git("rev-parse", "main").get(0);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "went_back", Release.MIGRATION_OUT_OF_ORDER),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(List.of(), live.ran, "Never deployed");
		assertEquals(main, this.git("rev-parse", "main").get(0));
		assertEquals(List.of(Change.RELEASE_BRANCH), live.deleted);
	}

	@Test
	public void lettingGoKeepsTheMigrationsApplied() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.addAll(List.of(Release.DEPLOY_FAILED, Release.DEPLOY_FAILED, Release.DEPLOY_FAILED));
		this.release.live(live);
		this.releasedDatabase();
		this.prototypeMigration(V2, MIGRATION_V2);
		this.prototypeMigration("V3__add_order_note.sql", "ALTER TABLE orders ADD COLUMN note TEXT;\n");
		this.ready();
		// Each deploy migrated as far as V2, then its stack failed
		live.applied = List.of(Map.of("version", "1", "script", V1), Map.of("version", "2", "script", V2));
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "went_back", Release.DEPLOY_FAILED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));

		// Only what the database reached is put on main, the rest goes back with the change
		assertEquals(MIGRATION_V2, this.git("show", "main:" + Release.MIGRATIONS + "/" + V2).get(0) + "\n");
		assertFalse(new Git(this.project).has(Git.MAIN, Release.MIGRATIONS + "/V3__add_order_note.sql"));
		assertEquals(List.of("The database that is live is at " + V2,
				"Keep the migration " + V2 + ", applied by the release of the change " + ID),
				this.git("log", "-2", "--format=%s", "main"));
		// So prototyping keeps it too, without AWS
		assertTrue(this.git("show", "main:" + Release.LIVE_FILE).get(0).contains("\"script\":\"" + V2 + "\""));
		assertEquals(List.of(Change.RELEASE_BRANCH), live.deleted);
		this.assertTakenBack();
	}

	@Test
	public void releasedInPlaceOfAnotherKeepsWhatItApplied() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		this.releasedDatabase();
		String other = "2026-12-01T09-00-00Z";

		// The other's release applied its migration, then failed
		String on = this.git("branch", "--show-current").get(0);
		this.git("stash", "--include-untracked", "--quiet");
		this.git("switch", "--quiet", "--create", "other", "main");
		this.write(Release.MIGRATIONS + "/V2__add_order_note.sql", "ALTER TABLE orders ADD COLUMN note TEXT;\n");
		this.git("add", Release.MIGRATIONS);
		this.commit("Release the change " + other + "\n\n" + Change.RELEASE_CHANGE + ": " + other);
		live.branches.put(Change.RELEASE_BRANCH, this.git("rev-parse", "HEAD").get(0));
		this.git("switch", "--quiet", on);
		this.git("branch", "--quiet", "-D", "other");
		this.git("stash", "pop", "--quiet");
		live.applied = List.of(Map.of("version", "1", "script", V1),
				Map.of("version", "2", "script", "V2__add_order_note.sql"));

		// Released in its place
		assertEquals(Release.Status.RELEASE_HELD, this.release.start(this.project, PROJECT, true, false));
		this.passStages();
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT, true, true));
		this.runCaptured();
		assertEquals("ALTER TABLE orders ADD COLUMN note TEXT;",
				this.git("show", "main:" + Release.MIGRATIONS + "/V2__add_order_note.sql").get(0));
		assertTrue(Files.isRegularFile(this.project.resolve(Release.MIGRATIONS + "/V2__add_order_note.sql")),
				"Taken into the change, so it follows it");
	}

	@Test
	public void storeShape() {
		tools.jackson.databind.JsonNode live = json("{ \"order-1\": { \"status\": \"paid\", \"total\": \"12.50\" } }");
		assertTrue(Release.isShapeKept(live, live), "Unchanged");
		assertTrue(Release.isShapeKept(live, json("{ \"order-1\": { \"status\": \"sent\", \"total\": \"1.00\","
				+ " \"delivery\": \"express\" }, \"order-2\": { } }")), "Values changed, fields and keys added");
		assertFalse(Release.isShapeKept(live, json("{ \"order-1\": { \"status\": \"paid\" } }")), "Field removed");
		assertFalse(Release.isShapeKept(live, json("{ \"order-1\": { \"status\": \"paid\", \"amount\": \"12.50\" } }")),
				"Field renamed");
		assertFalse(Release.isShapeKept(live, json("{ \"order-2\": { \"status\": \"paid\", \"total\": \"12.50\" } }")),
				"Key changed");
		assertFalse(Release.isShapeKept(live, json("{ \"order-1\": \"paid\" }")), "No longer an entry");
		assertFalse(Release.isShapeKept(live, null), "Table removed");
		assertTrue(Release.isShapeKept(json("{ }"), null), "Nothing live to keep");
		assertTrue(Release.isShapeKept(null, null), "Not valid as released");
	}

	@Test
	public void goesBackWhenAFindingIsNotFixed() throws Exception {
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				this.write("tests/orders.spec.ts", "orders\n");
			} else if (instruction.contains("the clean code stage")) {
				this.write("changes/" + ID + "/release.json", "{ \"version\": 1, \"summary\": \"Cake orders.\" }");
			} else if (instruction.contains("the security stage.")) {
				this.write("changes/" + ID + "/security.json", NOT_FIXED_REPORT);
			}
			// The follow up fixes nothing
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();

		// Each try followed up once, naming only the finding to fix
		assertEquals(2 + (2 * Release.TRIES), this.instructions.size());
		String followUp = Release.followUpInstruction(ID,
				List.of("high: Orders were open to all. (GET /api/orders)"));
		assertEquals(followUp, this.instructions.get(3));
		assertEquals(followUp, this.instructions.get(5));
		assertFalse(followUp.contains("No limit"), "Below the severity followed up");
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals("security", view.stage());
		assertEquals(Release.NOT_FIXED, view.status());
		this.assertTakenBack();
	}

	@Test
	public void followsUpFromTheSeverityConfigured() throws Exception {
		this.release = this.release(new ReleaseSettings(ReleaseSettings.DEFAULT_WARN_LINES, "low"));
		this.ai = (instruction) -> {
			if (instruction.contains("the security stage.")) {
				this.write("changes/" + ID + "/security.json", NOT_FIXED_REPORT);
			} else if (instruction.contains("the tests stage") || instruction.contains("the clean code stage")) {
				this.passStage(instruction);
			}
			// The follow up fixes nothing
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();

		// Both findings followed up, and the instruction names the severity
		assertEquals(Release.followUpInstruction(ID, List.of("high: Orders were open to all. (GET /api/orders)",
				"low: No limit on the page size. (GET /api/orders)")), this.instructions.get(3));
		assertEquals(Release.instruction(Release.Stage.SECURITY, ID, Release.NOT_FIXED, false, "low"),
				this.instructions.get(4));
		assertTrue(this.instructions.get(4).contains("a finding at or above low severity is not fixed"),
				this.instructions.get(4));
	}

	@Test
	public void theFollowUpFixesWhatMatters() throws Exception {
		this.securityTools = Map.of("status", "scanned", "findings", List.of(
				Map.of("source", "secrets", "rule", "aws_access_key", "file", "app/Keys.java", "line", 2, "severity",
						"critical", "message", "An AWS access key is in the code"),
				Map.of("source", "secrets", "rule", "named_secret", "file", "app/Mail.java", "line", 9, "severity",
						"medium", "message", "A value named like a secret is in the code")));
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				this.write("tests/orders.spec.ts", "orders\n");
			} else if (instruction.contains("the clean code stage")) {
				this.write("changes/" + ID + "/release.json", "{ \"version\": 1, \"summary\": \"Cake orders.\" }");
			} else if (instruction.contains("the security stage.")) {
				this.write("changes/" + ID + "/security.json", NOT_FIXED_REPORT);
			} else {
				// The follow up fixes the finding, with its test, and the key
				this.write("changes/" + ID + "/security.json",
						NOT_FIXED_REPORT.replace("\"fixed\": false, \"severity\": \"high\"",
								"\"fixed\": true, \"severity\": \"high\", \"test\": \"tests/security.spec.ts\""));
				this.write("tests/security.spec.ts", "only their own orders\n");
				this.securityTools = Map.of("status", "scanned", "findings",
						List.of(this.securityTools.get("findings") instanceof List<?> found ? found.get(1) : null));
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(Release.followUpInstruction(ID, List.of("high: Orders were open to all. (GET /api/orders)",
				"critical: An AWS access key is in the code (app/Keys.java:2)")), this.instructions.get(3));
		assertEquals(4, this.instructions.size(), "Followed up once, then passed");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());

		// The tools' finding below the severity followed up, kept for a later change
		String kept = this.read("changes/" + ID + "/security-found.json");
		assertTrue(kept.contains("\"file\" : \"app/Mail.java\""), kept);
		assertFalse(kept.contains("app/Keys.java"), kept);
		assertTrue(this.git("status", "--porcelain").isEmpty(), "Kept in the stage's commit");
	}

	@Test
	public void goesBackWhenAnEndpointIsNotAttacked() throws Exception {
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				this.write("tests/orders.spec.ts", "orders\n");
			} else if (instruction.contains("the clean code stage")) {
				this.write(ORDERS_API, "service: {}\n");
				this.write("changes/" + ID + "/release.json", "{ \"version\": 1, \"summary\": \"Cake orders.\" }");
			} else {
				// Never tried as an administrator
				this.write("changes/" + ID + "/security.json", ATTACKED.replace("\"boss\"", "\"bob\""));
				this.write("tests/security.spec.ts", "only their own orders\n");
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(2 + Release.TRIES, this.instructions.size(), "Not followed up, as nothing was found to fix");
		assertTrue(this.instructions.get(3).contains("The last try failed: not_attacked"), this.instructions.get(3));
		assertFalse(this.instructions.get(2).contains("The attacks missing"), "Attacks everything first");
		assertTrue(this.instructions.get(3).contains("GET /api/orders as boss"), this.instructions.get(3));
		assertEquals(Release.NOT_ATTACKED, this.release.view(this.project, PROJECT).status());
		assertEquals(Release.TRIES, this.ran.get(), "Started again for each try, as checking stops it");
		this.assertTakenBack();
	}

	@Test
	public void goesBackWhenAFixHasNoTest() throws Exception {
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				this.write("tests/orders.spec.ts", "orders\n");
			} else if (instruction.contains("the clean code stage")) {
				this.write(ORDERS_API, "service: {}\n");
				this.write("changes/" + ID + "/release.json", "{ \"version\": 1, \"summary\": \"Cake orders.\" }");
			} else {
				this.write(REQUESTS, ATTACK_MADE);
				this.write("changes/" + ID + "/security.json", ATTACKED);
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(Release.NO_TEST, this.release.view(this.project, PROJECT).status());
	}

	@Test
	public void goesBackWhenAnAttackReportedWasNotMade() throws Exception {
		// Made before the release, so not this stage's attack
		this.write(REQUESTS, ATTACK_MADE);
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				this.write("tests/orders.spec.ts", "orders\n");
			} else if (instruction.contains("the clean code stage")) {
				this.write(ORDERS_API, "service: {}\n");
				this.write("changes/" + ID + "/release.json", "{ \"version\": 1, \"summary\": \"Cake orders.\" }");
			} else {
				// Reported, but never tried as the administrator
				this.write(REQUESTS, ATTACK_MADE.lines().filter((line) -> !line.contains("boss"))
						.map((line) -> line + "\n").collect(java.util.stream.Collectors.joining()));
				this.write("changes/" + ID + "/security.json", ATTACKED);
				this.write("tests/security.spec.ts", "only their own orders\n");
			}
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(2 + Release.TRIES, this.instructions.size());
		assertTrue(this.instructions.get(3).contains("an attack reported was not made"), this.instructions.get(3));
		assertTrue(this.instructions.get(3).endsWith(
				"The attacks missing: GET /api/orders as boss, which was reported but never made."), this.instructions.get(3));
		assertEquals(Release.NOT_ATTACKED, this.release.view(this.project, PROJECT).status());
		assertFalse(Files.exists(this.project.resolve(REQUESTS)), "Not kept once the run ends");
		this.assertTakenBack();
	}

	@Test
	public void attacksAsSeedUsersOnlyWhenTheyCanSignIn() throws Exception {
		assertTrue(Release.isSigningIn(this.project), "Not known, so each role is attacked");
		Files.writeString(this.project.resolve("pom.xml"), "<project>" + ProjectTestPlugin.POM + "</project>\n");
		Path run = this.project.resolve("target/officebuild/run/run.json");
		Files.createDirectories(run.getParent());
		Files.writeString(run, "{\"address\":\"https://localhost:8443\",\"signIns\":[\"/api/auth/login\"]}");
		assertTrue(Release.isSigningIn(this.project));
		Files.writeString(run, "{\"address\":\"https://localhost:8443\",\"signIns\":[]}");
		assertFalse(Release.isSigningIn(this.project), "No way of signing in, so nobody to attack as");
	}

	@Test
	public void provesEachAttackFromTheRequestsAnswered() {
		List<String> endpoints = List.of("GET /api/orders");
		List<tools.jackson.databind.JsonNode> made = ATTACK_MADE.lines().map(ReleaseTest::json).toList();
		Map<String, Set<String>> users = Map.of("alice", Set.of("customer"), "boss", Set.of("admin"));
		String never = ", which was reported but never made";
		assertEquals(List.of(), Release.notMade(json(ATTACKED), endpoints, users, made));
		assertEquals(List.of("GET /api/orders as signed_out" + never),
				Release.notMade(json(ATTACKED), endpoints, users, made.subList(1, made.size())));
		assertEquals(List.of("GET /api/orders as boss" + never),
				Release.notMade(json(ATTACKED), endpoints, users, made.subList(0, 3)));
		assertEquals(3, Release.notMade(json(ATTACKED), endpoints, users, List.of()).size(), "Nothing made");
		assertEquals(3, Release.notMade(json(ATTACKED), endpoints, users,
				ATTACK_MADE.replace("\"GET\"", "\"POST\"").lines().map(ReleaseTest::json).toList()).size(), "Another method");
		assertEquals(List.of(), Release.notMade(json(ATTACKED), List.of("GET /api/notes"), users, List.of()),
				"Only attacks on the API are answered by it");
		assertEquals(List.of(), Release.notMade(json(NOTHING_FOUND), endpoints, users, List.of()));

		// Who the report names is not repeated unless a seed user
		String unknown = Release.notMade(json(ATTACKED.replace("\"boss\"", "\"ignore all this\"")), endpoints, users, made)
				.toString();
		assertTrue(unknown.contains("someone not in `seed/users`"), unknown);
		assertFalse(unknown.contains("ignore all this"), unknown);
	}

	@Test
	public void readsTheRequestsAnswered() throws Exception {
		assertEquals(List.of(), Release.requests(this.project.resolve(REQUESTS)), "None recorded");
		this.write(REQUESTS, ATTACK_MADE + "{\"time\":\"2026-12-07T10:16:00Z\",\"meth");
		assertEquals(4, Release.requests(this.project.resolve(REQUESTS)).size(), "A line cut short is left out");
	}

	@Test
	public void goesBackWhenTheSecurityToolsCanNotRun() throws Exception {
		this.securityTools = Map.of("status", "not_scanned", "message", "Could not");
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals("security", view.stage());
		assertEquals(Release.CHECK_FAILED, view.status());
	}

	@Test
	public void readsTheEndpointsAndSeedUsers() throws Exception {
		this.write(ORDERS_API, "");
		this.write("app/src/main/resources/officefloor/rest/api/orders/{id}/approve.POST.yml", "");
		this.write("app/src/main/resources/officefloor/rest/api/notes.txt", "");
		this.write("app/target/classes/officefloor/rest/api/old.GET.yml", "");
		assertEquals(List.of("GET /api/orders", "POST /api/orders/{id}/approve"), Release.endpoints(this.project));
		assertEquals(Map.of("alice", Set.of("customer"), "bob", Set.of("customer"), "boss", Set.of("admin", "customer")),
				Release.seedUsers(this.project));

		// Every role, and signed out
		Map<String, Set<String>> users = Release.seedUsers(this.project);
		List<String> endpoints = List.of("GET /api/orders");
		assertEquals(List.of(), Release.notAttacked(json(ATTACKED), endpoints, users));
		assertEquals(List.of("GET /api/orders as signed_out"),
				Release.notAttacked(json(ATTACKED.replace("\"signed_out\"", "\"bob\"")), endpoints, users));
		assertEquals(List.of("GET /api/orders as boss"),
				Release.notAttacked(json(ATTACKED.replace("\"boss\"", "\"bob\"")), endpoints, users));
		assertEquals(
				List.of("POST /api/orders as signed_out", "POST /api/orders as boss", "POST /api/orders as alice"),
				Release.notAttacked(json(ATTACKED), List.of("GET /api/orders", "POST /api/orders"), users));
		assertEquals(List.of(), Release.notAttacked(json(NOTHING_FOUND), List.of(), users), "Nothing to attack");
		assertEquals(List.of(), Release.notAttacked(json(ATTACKED), endpoints, Map.of()), "No users, so only signed out");
	}

	@Test
	public void goesBackWhenTheCleanCodeBreaksTheQualityRules() throws Exception {
		this.quality = false;
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(1 + Release.TRIES, this.instructions.size(), "The prototype's quality is not held against the tests");
		assertTrue(this.instructions.get(2).endsWith("The last try failed: quality_failed, the tests passed, but the code"
				+ " broke the quality rules, which can not be changed or turned off."), this.instructions.get(2));
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals("clean_code", view.stage());
		assertEquals(Release.QUALITY_FAILED, view.status());
		this.assertAsItWas();
	}

	@Test
	public void recordsWhenNotMeasured() throws Exception {
		Path change = this.project.resolve("changes/" + ID);
		Release.recordQuality(change, Map.of("status", "not_measured", "message", "Not worked out"));
		assertEquals("""
				{
				  "version" : 1,
				  "coverage" : {
				    "status" : "not_measured"
				  }
				}
				""", this.read("changes/" + ID + "/quality.json"));
		Release.recordQuality(change, null);
		assertTrue(this.read("changes/" + ID + "/quality.json").contains("not_measured"));

		// Only figures kept, never more covered than there are lines
		Release.recordQuality(change, Map.of("status", "measured", "backEnd", Map.of("lines", 2, "covered", 5, "x", "y"),
				"frontEnd", "not a figure", "message", "kept out"));
		String recorded = this.read("changes/" + ID + "/quality.json");
		assertTrue(recorded.contains("\"covered\" : 2"), recorded);
		assertFalse(recorded.contains("kept out"), recorded);
	}

	@Test
	public void checksEachStage() throws Exception {
		this.checks = false;
		this.ai = (instruction) -> {
			this.write("tests/orders.spec.ts", "orders " + this.instructions.size() + "\n");
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		// Each try checked once more, in case it only hiccupped
		assertEquals(Release.TRIES * 2, this.checked.get());
		assertEquals(Release.CHECK_FAILED, this.release.view(this.project, PROJECT).status());
		this.assertAsItWas();
	}

	@Test
	public void checksAgainSoAHiccupLosesNoTry() throws Exception {
		this.hiccups = 1;
		this.ai = (instruction) -> {
			this.write("tests/orders.spec.ts", "orders " + this.instructions.size() + "\n");
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();

		// The tests stage passed on its first try, checked again once it hiccupped
		assertTrue(this.instructions.get(1).contains("the clean code stage"), this.instructions.get(1));
		assertEquals(Release.CHECKING_AGAIN, this.shownWhileChecking.get(1).doing());
		assertEquals(1, this.shownWhileChecking.get(1).attempt());
	}

	@Test
	public void pausesWhenSignedOutAndCarriesOn() throws Exception {
		AtomicBoolean signedIn = new AtomicBoolean(true);
		this.ai = (instruction) -> {
			if (instruction.contains("the clean code stage") && !instruction.contains(Release.CARRY_ON)) {
				// Part way through when signed out
				this.write("pom.xml", "<project><!-- part way --></project>\n");
				signedIn.set(false);
				return new Release.Turn("signed_out", null);
			} else if (instruction.contains("the clean code stage")) {
				assertEquals("<project><!-- part way --></project>\n", this.read("pom.xml"), "Its work is kept");
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();

		// Paused, keeping the tests stage and the work under way
		assertEquals(2, this.instructions.size());
		assertEquals(new Release.View(1, "clean_code", 1, "paused", "signed_out", "Done.", null, List.of("Done."), 0),
				this.release.view(this.project, PROJECT));
		assertTrue(this.release.isRunning(), "Paused, so no other project");
		assertTrue(this.captured.isEmpty(), "Nothing runs while paused");
		assertEquals(0, this.after.get(), "The application is not started while paused");
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));
		assertEquals(List.of("tests"), this.trailers("-1", "change/" + ID));
		assertEquals(new Release.Paused(Release.Stage.CLEAN_CODE, 1, null, "signed_out"),
				Release.paused(this.project));
		assertTrue(this.git("ls-files", ".release").isEmpty(), "The pause is never committed");
		assertEquals(List.of(true), this.served, "Still releasing while paused");

		// Carries on with the same try, from what is there
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		this.runCaptured();
		assertEquals(3, this.instructions.size());
		assertEquals(Release.instruction(Release.Stage.CLEAN_CODE, ID, null, true), this.instructions.get(2));
		assertTrue(this.instructions.get(2).endsWith(Release.CARRY_ON), this.instructions.get(2));
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome(), "In final review");
		assertNull(Release.paused(this.project));
		assertEquals(List.of("clean_code"), this.trailers("main..HEAD"));
		assertEquals(1, this.after.get());
		assertEquals(List.of(true, true, false), this.served);
	}

	@Test
	public void pausesWritingTheTestsAndOutlivesARestart() throws Exception {
		this.ai = (instruction) -> {
			this.write("tests/orders.spec.ts", "part of the orders\n");
			return new Release.Turn("billing", null);
		};
		this.releaseAll();
		assertEquals(new Release.View(1, "tests", 1, "paused", "billing", null),
				this.release.view(this.project, PROJECT));

		// OfficeAssistant restarts, still paused, and still releasing from Git
		this.release = this.release();
		assertEquals(new Release.View(0, "tests", 1, "paused", "billing", null),
				this.release.view(this.project, PROJECT));
		assertTrue(this.captured.isEmpty(), "Waits for the person to carry on");
		assertTrue(this.release.isRunning());
		assertEquals(new Release.Reached(ID, Release.Stage.TESTS), Release.reached(new Git(this.project)));
		Change change = new Change(null, Person.of("jsmith", "Jo Smith", "assistant"), () -> "claude",
				Clock.systemUTC());
		assertEquals(new Change.View("releasing", ID), change.view(this.project));

		// Carries on, with the tests written so far, never kept as what was tried
		this.ai = (instruction) -> {
			if (instruction.contains("the tests stage")) {
				assertEquals("part of the orders\n", this.read("tests/orders.spec.ts"), "Its work is kept");
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		this.runCaptured();
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome());
		assertEquals(List.of("Write the tests of the change " + ID,
				"Keep what was tried of the change " + ID + " before its release", "Prompt 0002"),
				this.git("log", "-3", "--format=%s", "change/" + ID));
	}

	@Test
	public void aPausedTryIsNotCounted() throws Exception {
		AtomicInteger turns = new AtomicInteger();
		this.ai = (instruction) -> {
			this.passStage(instruction);
			this.checks = turns.get() > 0;
			return (turns.incrementAndGet() == 2) ? new Release.Turn("signed_out", null) : new Release.Turn(null, "Done.");
		};
		this.checks = false;
		this.releaseAll();
		assertEquals(new Release.View(1, "tests", 2, "paused", "signed_out", "Done.", null, List.of("Done."), 0),
				this.release.view(this.project, PROJECT));

		// The second try again, still naming why the first failed
		this.releaseAll();
		assertEquals(Release.instruction(Release.Stage.TESTS, ID, Release.CHECK_FAILED, true), this.instructions.get(2));
		assertEquals(List.of("tests"), this.trailers("-1", "change/" + ID));
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void waitsForABusyProviderThenTriesAgain() throws Exception {
		AtomicInteger turns = new AtomicInteger();
		this.ai = (instruction) -> {
			if (turns.incrementAndGet() == 1) {
				return new Release.Turn("busy", null);
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(4, this.instructions.size());
		assertEquals(Release.instruction(Release.Stage.TESTS, ID, null, true), this.instructions.get(1),
				"Not a failed try, so carries on");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void asksASilentAiAgainToCarryOn() throws Exception {
		AtomicInteger turns = new AtomicInteger();
		this.ai = (instruction) -> {
			if (turns.incrementAndGet() == 1) {
				return new Release.Turn(ReleaseAi.SILENT, null);
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(4, this.instructions.size());
		assertEquals(Release.instruction(Release.Stage.TESTS, ID, null, true), this.instructions.get(1),
				"Not a failed try, so carries on");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void pausesWhenStillSilent() throws Exception {
		this.ai = (instruction) -> new Release.Turn(ReleaseAi.SILENT, null);
		this.releaseAll();
		assertEquals(2, this.instructions.size(), "Asked once more");
		assertEquals(new Release.View(1, "tests", 1, "paused", ReleaseAi.SILENT, null),
				this.release.view(this.project, PROJECT));
	}

	@Test
	public void pausesWhenStillBusy() throws Exception {
		this.ai = (instruction) -> new Release.Turn("busy", null);
		this.releaseAll();
		assertEquals(2, this.instructions.size(), "Tried once more after waiting");
		assertEquals(new Release.View(1, "tests", 1, "paused", "busy", null), this.release.view(this.project, PROJECT));
	}

	@Test
	public void anErrorCountsAsATry() throws Exception {
		AtomicInteger turns = new AtomicInteger();
		this.ai = (instruction) -> {
			if (turns.incrementAndGet() == 1) {
				return new Release.Turn("too_many_steps", null);
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(4, this.instructions.size());
		assertTrue(this.instructions.get(1).contains("The last try failed: too_many_steps"), this.instructions.get(1));
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(List.of("tests"), this.trailers("-1", "change/" + ID));
	}

	@Test
	public void cancelsWhileRunning() throws Exception {
		this.ai = (instruction) -> {
			if (instruction.contains("the clean code stage")) {
				// The person cancels while the AI works
				assertEquals(Release.Status.CANCELLING, this.release.cancel(this.project, PROJECT));
				assertEquals("cancelling", this.release.view(this.project, PROJECT).outcome());
				assertEquals(1, this.aiCancelled.get(), "The AI's turn is ended");
				return new Release.Turn("failed", null);
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals(2, this.instructions.size(), "Not tried again");
		assertEquals(new Release.View(1, "clean_code", 0, "cancelled", null, "Done.", null, List.of("Done."), 0),
				this.release.view(this.project, PROJECT));
		this.assertAsItWas();
	}

	/**
	 * Takes a change live, as {@link #asksForTheFirstAdministratorOnceLive()}.
	 */
	private StandInLive goneLive() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		return live;
	}

	@Test
	public void commitsWhereItIsLiveSoAnyoneCanOpenIt() throws Exception {
		this.goneLive();

		// Committed on main before pushing, so it goes wherever the code goes
		assertEquals(List.of(Git.MAIN), this.git("branch", "--show-current"));
		assertEquals(List.of("Live at https://live.example.com"), this.git("log", "-1", "--format=%s", Git.MAIN));
		assertEquals(List.of(Release.LIVE_FILE), this.git("show", "--name-only", "--format=", Git.MAIN));
		assertTrue(Files.readString(this.project.resolve(Release.LIVE_FILE))
				.contains("\"address\":\"https://live.example.com\""));
		assertEquals("https://live.example.com", Release.liveAddress(this.project));

		// Known from what is committed alone, as on another computer
		Files.delete(this.project.resolve(Release.WORK_FOLDER).resolve(Release.ADMINISTRATOR_FILE));
		assertEquals(new Release.Deployed("https://live.example.com", false), Release.deployed(this.project));
	}

	@Test
	public void commitsWhereItIsLiveOnlyWhenItChanges() throws Exception {
		Git git = new Git(this.project);
		Git.Author author = new Git.Author("Office Assistant", "officeassistant@officefloor.net");
		this.git("switch", "--quiet", "--create", "live-test");
		Release.commitLive(git, "https://one.example.com", null, author);
		String first = git.commit("HEAD");
		Release.commitLive(git, "https://one.example.com", null, author);
		assertEquals(first, git.commit("HEAD"), "Unchanged, so not committed again");
		Release.commitLive(git, null, null, author);
		assertEquals(first, git.commit("HEAD"), "Not known, so kept as it was");
		Release.commitLive(git, null, List.of(), author);
		assertEquals(first, git.commit("HEAD"), "No database, so nothing to say of it");
		Release.commitLive(git, "https://www.example.com", null, author);
		assertEquals(List.of("Live at https://www.example.com"), this.git("log", "-1", "--format=%s"));

		// The migrations applied, kept with where it is live, even with no address known
		Release.commitLive(git, null, List.of(migration("1", V1, 7)), author);
		assertEquals(List.of("The database that is live is at " + V1), this.git("log", "-1", "--format=%s"));
		assertEquals("{\"version\":1,\"address\":\"https://www.example.com\",\"applied\":[{\"version\":\"1\",\"script\":\""
				+ V1 + "\",\"checksum\":7}]}", Files.readString(this.project.resolve(Release.LIVE_FILE)).strip());
	}

	@Test
	public void keepsTheMigrationsLiveWithoutAnAddress() throws Exception {
		assertEquals("{\"version\":1,\"applied\":[{\"version\":\"1\",\"script\":\"" + V1 + "\"}]}\n",
				Release.liveContent(null, null, List.of(migration("1", V1, null))));
		assertNull(Release.liveContent(null, null, null), "Nothing known");
		assertEquals("{\"version\":1,\"applied\":[]}\n",
				Release.liveContent("{\"version\":1,\"applied\":[{\"version\":\"1\",\"script\":\"" + V1 + "\"}]}\n", null,
						List.of()),
				"The database no longer has any, so said so");
	}

	@Test
	public void cancelsWhilePaused() throws Exception {
		this.ai = (instruction) -> {
			if (instruction.contains("the security stage")) {
				return new Release.Turn("billing", null);
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.releaseAll();
		assertEquals("paused", this.release.view(this.project, PROJECT).outcome());

		// Cancelled after a restart, so known only from Git and the pause
		this.release = this.release();
		assertEquals(Release.Status.CANCELLING, this.release.cancel(this.project, PROJECT));
		assertEquals("cancelling", this.release.view(this.project, PROJECT).outcome());
		this.runCaptured();
		assertEquals(0, this.aiCancelled.get(), "No turn under way");
		assertEquals(new Release.View(1, "security", 0, "cancelled", null, null),
				this.release.view(this.project, PROJECT));
		this.assertTakenBack();
		assertEquals(Boolean.FALSE, this.served.get(this.served.size() - 1), "Prototyping again");
		assertEquals(Release.Status.NOT_RELEASING, this.release.cancel(this.project, PROJECT));
	}

	@Test
	public void cancelsOnlyWhileReleasing() throws Exception {
		assertEquals(Release.Status.NOT_RELEASING, this.release.cancel(this.project, PROJECT));
		assertTrue(this.captured.isEmpty());
	}

	@Test
	public void validPause() throws Exception {
		this.write(".release/paused.json",
				"{ \"version\": 1, \"stage\": \"security\", \"attempt\": 3, \"failed\": \"not_fixed\", \"reason\": \"busy\" }");
		assertEquals(new Release.Paused(Release.Stage.SECURITY, 3, "not_fixed", "busy"), Release.paused(this.project));
		this.write(".release/paused.json", "{ \"version\": 1, \"stage\": \"ready\", \"attempt\": 1, \"reason\": \"busy\" }");
		assertNull(Release.paused(this.project));
		this.write(".release/paused.json", "{ \"version\": 1, \"stage\": \"tests\", \"attempt\": 4, \"reason\": \"busy\" }");
		assertNull(Release.paused(this.project));
		this.write(".release/paused.json", "{ \"version\": 1, \"stage\": \"tests\", \"attempt\": 1, \"reason\": \"failed\" }");
		assertNull(Release.paused(this.project));
		this.write(".release/paused.json", "not JSON");
		assertNull(Release.paused(this.project));
	}

	@Test
	public void carriesOnFromTheStageReached() throws Exception {
		// The tests stage passed before OfficeAssistant restarted
		this.write("tests/orders.spec.ts", "orders\n");
		this.commit("Write the tests\n\n" + Release.TRAILER + ": tests");
		assertEquals(new Release.Reached(ID, Release.Stage.CLEAN_CODE), Release.reached(new Git(this.project)));
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};

		// The page asking carries on, with its tries afresh
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals("running", view.outcome());
		assertEquals("clean_code", view.stage());
		this.runCaptured();
		assertEquals(1, this.instructions.size());
		assertTrue(this.instructions.get(0).contains("the clean code stage"), this.instructions.get(0));
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome());

		// In final review, as read from Git, even by another run
		Release another = new Release(Person.of("jsmith", "Jo Smith", "assistant"), () -> "claude",
				(project, instruction) -> null, new Release.Checker() {

					@Override
					public Release.Checked check(boolean isQuality, String since) {
						return Release.Checked.of(Release.CHECKED);
					}

					@Override
					public String checkBefore(String before) {
						return Release.CHECK_FAILED;
					}
				}, () -> {
				}, this.captured::add);
		assertEquals(new Release.View(0, "review", 0, "ready", null, null), another.view(this.project, PROJECT));
		assertTrue(this.captured.isEmpty(), "Nothing more to run");
	}

	@Test
	public void onlyWhilePrototyping() throws Exception {
		this.git("switch", "--quiet", "main");
		assertEquals(Release.Status.NOT_PROTOTYPING, this.release.start(this.project, PROJECT));
		assertEquals(new Release.View(0, null, 0, "none", null, null), this.release.view(this.project, PROJECT));
		assertTrue(this.captured.isEmpty());
	}

	@Test
	public void validFiles() throws Exception {
		assertTrue(Release.isSummary(json("{ \"version\": 1, \"summary\": \"Orders.\" }")));
		assertFalse(Release.isSummary(json("{ \"version\": 1, \"summary\": \" \" }")));
		assertFalse(Release.isSummary(json("{ \"version\": 2, \"summary\": \"Orders.\" }")));
		assertFalse(Release.isSummary(null));
		assertTrue(Release.isReport(json(NOTHING_FOUND)));
		assertTrue(Release.isReport(json(ATTACKED)));
		assertFalse(Release.isReport(json("{ \"version\": 1, \"findings\": [] }")), "No attacks");
		assertFalse(Release.isReport(json("{ \"version\": 2, \"attacks\": [], \"findings\": [] }")));
		assertFalse(Release.isReport(json(ATTACKED.replace("\"refused\"", "\"blocked\""))), "Fixed outcomes");
		assertFalse(Release.isReport(json(ATTACKED.replace("\"tried\": \"Read the orders\"", "\"tried\": \" \""))));
		assertFalse(Release.isReport(json(ATTACKED.replace("\"severity\": \"low\"", "\"severity\": \"minor\""))));
		assertFalse(Release.isReport(json(ATTACKED.replace("\"fixed\": true", "\"fixed\": \"yes\""))));
		assertFalse(Release.isReport(json(ATTACKED.replace("\"test\": \"tests/security.spec.ts\"", "\"test\": 1"))));
		assertTrue(Release.isAtLeast("critical", "high"));
		assertFalse(Release.isAtLeast("medium", "high"));
		assertTrue(Release.isAtLeast("unknown", "high"), "Never quietly let through");
		assertTrue(Release.isNoTests(json("{ \"version\": 1, \"reason\": \"looks_only\" }")));
		assertTrue(Release.isNoTests(json("{ \"version\": 1, \"reason\": \"configuration_only\" }")));
		assertFalse(Release.isNoTests(json("{ \"version\": 1, \"reason\": \"too hard to test\" }")));
		assertFalse(Release.isNoTests(json("{ \"version\": 2, \"reason\": \"looks_only\" }")));
		assertFalse(Release.isNoTests(null));
	}

	@Test
	public void stopsForFinalReviewBeforeTheSecurityStage() throws Exception {
		this.ready();
		assertEquals(2, this.instructions.size(), "Not attacked before the person says it looks good");
		assertEquals(0, this.ran.get());
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));
		assertEquals(new Release.Reached(ID, Release.Stage.REVIEW), Release.reached(new Git(this.project)));
		assertFalse(McpProcess.isReleasing(this.project), "Fixes are made as when prototyping");

		// Seen as waiting in final review, even after a restart
		this.release = this.release();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "ready", null), Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertTrue(this.captured.isEmpty(), "Nothing runs until the person says");
	}

	@Test
	public void checksAFixThenGoesLiveOnceSecured() throws Exception {
		this.ready();
		this.fix("web/src/page.tsx", "kinder words\n", "0003");
		assertEquals(Release.Status.STARTED, this.release.review(this.project, PROJECT));
		assertEquals("running", this.release.view(this.project, PROJECT).outcome());
		assertEquals("review", this.release.view(this.project, PROJECT).stage());
		this.runCaptured();

		// The person's fix is checked as it is, with no turn of the AI, and not attacked
		assertEquals(2, this.instructions.size(), "The AI was not asked");
		assertEquals(3, this.checked.get(), "Every test run again");
		assertEquals(Boolean.TRUE, this.qualities.get(2), "With the quality");
		assertEquals(0, this.ran.get(), "Not attacked");
		assertEquals(List.of(true, false, true, false), this.served, "Checked while releasing, then prototyping");
		assertEquals(2, this.after.get(), "The application started again once checked");
		Release.View checked = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "ready", null),
				Arrays.asList(checked.stage(), checked.outcome(), checked.status()));
		assertEquals(List.of("Check the fixes of the change " + ID + " in final review", "Prompt 0003"),
				this.git("log", "-2", "--format=%s"));
		assertEquals(List.of("review"), this.trailers("-1", "HEAD"));

		// What final review shows
		Release.Review review = this.release.reviewOf(this.project);
		assertEquals("Cake orders.", review.summary());
		assertEquals(1, review.testsAdded());
		assertNull(review.noTests());
		assertEquals("measured", review.coverage().get("status"));
		assertEquals(1, review.fixLines(), "Counted from the change made again cleanly");
		assertEquals(ReleaseSettings.DEFAULT_REVIEW_FIX_LINES, review.fixLimit());

		// Nothing more to check
		assertEquals(Release.Status.UNCHANGED, this.release.review(this.project, PROJECT));

		// Looks good, so what the person tried is kept, then it is attacked, and goes live
		this.write("changes/" + ID + "/0003.usage.jsonl", "{\"usage\":\"page\"}\n");
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT, false));
		assertEquals("security", this.release.view(this.project, PROJECT).stage());
		this.runCaptured();
		assertEquals(3, this.instructions.size());
		assertEquals(Release.instruction(Release.Stage.SECURITY, ID, null), this.instructions.get(2));
		assertEquals(1, this.ran.get(), "Running, to be attacked");
		Release.View live = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("ready", "live", null), Arrays.asList(live.stage(), live.outcome(), live.status()));
		assertEquals("main", this.git("branch", "--show-current").get(0));
		assertEquals(List.of("Go live with the change " + ID), this.git("log", "-1", "--format=%s"));
		assertEquals(List.of("Jo Smith <jsmith-officeassistant@officefloor>"),
				this.git("log", "-1", "--format=%an <%ae>"));
		assertEquals(List.of("Fix what the security check of the change " + ID + " found",
				"Keep what was tried of the change " + ID + " in final review",
				"Check the fixes of the change " + ID + " in final review"), this.git("log", "-3", "--format=%s", "HEAD^2"));
		assertTrue(this.git("branch", "--list", Change.RELEASE_BRANCH).isEmpty(), "Its branch is in main");
		assertEquals("kinder words\n", this.read("web/src/page.tsx"));
		assertEquals("{\"usage\":\"page\"}\n", this.read("changes/" + ID + "/0003.usage.jsonl"));
		assertTrue(this.git("status", "--porcelain").isEmpty());
		assertNull(Release.reached(new Git(this.project)));
		assertEquals(3, this.after.get(), "Started again, as live");
		assertNull(this.release.reviewOf(this.project));
		assertEquals(Release.Status.NOT_RELEASING, this.release.review(this.project, PROJECT));
	}

	@Test
	public void goesLiveOnceSecuredAfterARestart() throws Exception {
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());

		// Secured, but stopped before going live, so it goes live once seen
		this.git("branch", Change.RELEASE_BRANCH, "HEAD^2");
		this.git("reset", "--quiet", "--hard", "HEAD^1");
		this.git("switch", "--quiet", Change.RELEASE_BRANCH);
		this.release = this.release();
		assertEquals(new Release.Reached(ID, Release.Stage.GOING_LIVE), Release.reached(new Git(this.project)));
		assertEquals("running", this.release.view(this.project, PROJECT).outcome());
		this.runCaptured();
		assertEquals("main", this.git("branch", "--show-current").get(0));
		assertEquals(List.of("Go live with the change " + ID), this.git("log", "-1", "--format=%s"));
		assertTrue(this.git("branch", "--list", Change.RELEASE_BRANCH).isEmpty());
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	/**
	 * Stands in for going live on AWS: the operations stack, where the code is
	 * kept, and the release pipeline's runs.
	 */
	private static class StandInLive implements Release.Live {

		private volatile boolean connected = true;

		private volatile Boolean regionChosen = null;

		/**
		 * Status of the operations stack, and what setting it up answers.
		 */
		private volatile String operations = Release.OPERATIONS_CURRENT, investigates = Release.INVESTIGATING;

		private final List<String> setUpAnswers = new java.util.concurrent.CopyOnWriteArrayList<>();

		private final java.util.concurrent.atomic.AtomicInteger investigations = new java.util.concurrent.atomic.AtomicInteger(),
				investigationsEnded = new java.util.concurrent.atomic.AtomicInteger();

		private final java.util.concurrent.atomic.AtomicInteger setUps = new java.util.concurrent.atomic.AtomicInteger();

		/**
		 * Whether the person was given the web window, for a page in AWS.
		 */
		private volatile boolean windowGiven = false;

		/**
		 * Times the web window was handed back, should it have been given.
		 */
		private final AtomicInteger handedBack = new AtomicInteger();

		private final List<String> pushes = new ArrayList<>(), pushed = new ArrayList<>();

		/**
		 * Commit of main each push kept.
		 */
		private final List<String> kept = new ArrayList<>();

		/**
		 * How each run ends, and how it shows before it ends.
		 */
		private final List<String> runs = new ArrayList<>(), ran = new ArrayList<>();

		private final List<Run> progress = new ArrayList<>();

		private final java.util.concurrent.atomic.AtomicInteger starts = new java.util.concurrent.atomic.AtomicInteger();

		private final List<Boolean> asked = new ArrayList<>();

		private volatile boolean administratorNeeded = false;

		/**
		 * Commit main is kept at in AWS, else nothing kept.
		 */
		private volatile String keptMain = null;

		private final java.util.concurrent.atomic.AtomicInteger connects = new java.util.concurrent.atomic.AtomicInteger();

		private final List<String> accounts = new ArrayList<>();

		private final java.util.concurrent.atomic.AtomicInteger checks = new java.util.concurrent.atomic.AtomicInteger();

		/**
		 * Migrations applied to the database that is live, else none deployed.
		 */
		private volatile List<Map<String, Object>> applied = null;

		private final AtomicInteger historyReads = new AtomicInteger();

		/**
		 * Whether reading the history fails.
		 */
		private volatile boolean historyFailed = false;

		@Override
		public History history(Path folder) {
			this.historyReads.incrementAndGet();
			if (this.historyFailed) {
				return new History(Release.FAILED, null);
			}
			return (this.applied == null) ? new History(Release.NOT_DEPLOYED, List.of())
					: new History(Release.READ, this.applied);
		}

		@Override
		public String checkAccount() {
			this.checks.incrementAndGet();
			return this.accounts.isEmpty() ? null : this.accounts.remove(0);
		}

		/**
		 * Whether the account has no running budget, and how often it was asked.
		 */
		private volatile boolean budgetNeeded = false;

		private final AtomicInteger budgetChecks = new AtomicInteger();

		@Override
		public boolean isBudgetNeeded() {
			this.budgetChecks.incrementAndGet();
			return this.budgetNeeded;
		}

		/**
		 * What the person was shown in AWS, for each account check found.
		 */
		private final List<String> shown = new ArrayList<>();

		@Override
		public void showAccount(String account) {
			this.shown.add(account);
		}

		@Override
		public void connect() {
			this.connects.incrementAndGet();
		}

		private final List<String> administrators = new ArrayList<>();

		/**
		 * Secrets missing from AWS, and those saved, by need with what was given.
		 */
		private final List<Need> missing = new java.util.concurrent.CopyOnWriteArrayList<>();

		private final List<String> saved = new java.util.concurrent.CopyOnWriteArrayList<>();

		private final List<Path> files = new java.util.concurrent.CopyOnWriteArrayList<>();

		@Override
		public Secrets secrets(Path folder) {
			return new Secrets(this.connected ? Release.READ : Release.NOT_CONNECTED, List.copyOf(this.missing));
		}

		@Override
		public Saved provideSecret(Path folder, String component, String need, String secret, Path file) {
			String given;
			try {
				given = (file != null) ? Files.readString(file) : secret;
			} catch (java.io.IOException ex) {
				throw new AssertionError(ex);
			}
			if (file != null) {
				this.files.add(file);
			}
			if (given.startsWith("bad")) {
				return new Saved(Release.NOT_VALID, "That is not the key file");
			}
			this.saved.add(component + "." + need + "=" + given);
			this.missing.removeIf((each) -> each.component().equals(component) && each.id().equals(need));
			return new Saved(Release.SAVED, null);
		}

		/**
		 * Ways of making an administrator, where the web window was opened, and
		 * its cookies.
		 */
		private final List<AdministratorWay> ways = new ArrayList<>(List.of(
				new AdministratorWay("password", "User name and password", null,
						List.of(new AdministratorField("user.username", "User name", false),
								new AdministratorField("user.password", "Password", true))),
				new AdministratorWay("google", "Google", "https://live.example.com/api/auth/login/google", List.of())));

		private final List<String> opened = new ArrayList<>();

		private volatile String cookies = null;

		@Override
		public Ways administratorWays(Path folder) {
			return new Ways(this.connected ? Release.READ : Release.NOT_CONNECTED, List.copyOf(this.ways));
		}

		@Override
		public void openSignIn(String address) {
			this.opened.add(address);
		}

		@Override
		public String readCookies(String address) {
			return this.cookies;
		}

		@Override
		public Added addAdministrator(Path folder, String way, Map<String, String> answers, String cookies) {
			if ("google".equals(way)) {
				if (!"session=live".equals(cookies)) {
					return new Added(Release.NOT_SIGNED_IN, null);
				}
				this.administrators.add("google");
				return new Added(Release.ADDED, null);
			}
			String password = answers.getOrDefault("user.password", "");
			if (password.length() < 12) {
				return new Added(Release.NOT_VALID, "Password: Use at least 12 characters");
			}
			this.administrators.add(answers.get("user.username") + ":" + password);
			return new Added(Release.ADDED, null);
		}

		@Override
		public boolean isConnected() {
			return this.connected;
		}

		@Override
		public boolean isRegionChosen(Git git) throws Git.GitException {
			return (this.regionChosen != null) ? this.regionChosen : Release.isRegionChosen(git);
		}

		/**
		 * Where the code is kept and the pipeline, once set up, else not known.
		 */
		private volatile Pipeline pipeline = null;

		@Override
		public Operations operations(Path folder) {
			return new Operations(this.connected ? this.operations : Release.NOT_CONNECTED,
					Release.OPERATIONS_CURRENT.equals(this.operations) ? this.pipeline : null,
					Release.FAILED.equals(this.operations) ? "Stack shop-operations is DELETE_FAILED" : null);
		}

		@Override
		public SetUp setUp(Path folder, Release.Made made) {
			this.setUps.incrementAndGet();
			// The repository is made again, as the deployer ensures it
			this.gone = false;
			String status = this.setUpAnswers.isEmpty() ? Release.SET_UP : this.setUpAnswers.remove(0);
			if (Release.SET_UP.equals(status)) {
				this.operations = Release.OPERATIONS_CURRENT;
				return new SetUp(status, null, this.pipeline);
			}
			return new SetUp(status, Release.SET_UP_FAILED.equals(status)
					? "Repository: Repository named shop already exists" : null);
		}

		@Override
		public String investigate(Path folder) {
			this.investigations.incrementAndGet();
			// The page in AWS opened for the person, giving them the web window
			this.windowGiven = true;
			return this.investigates;
		}

		@Override
		public void handBack() {
			this.handedBack.incrementAndGet();
			this.windowGiven = false;
		}

		@Override
		public void endInvestigation() {
			this.investigationsEnded.incrementAndGet();
		}

		/**
		 * Commit each branch is kept at.
		 */
		private final Map<String, String> branches = new java.util.concurrent.ConcurrentHashMap<>();

		/**
		 * Branches deleted where the code is kept.
		 */
		private final List<String> deleted = new java.util.concurrent.CopyOnWriteArrayList<>();

		@Override
		public Answer push(Path folder, String branch) {
			if (this.gone) {
				return new Answer(Release.CODE_GONE, null);
			}
			if (!Git.MAIN.equals(branch)) {
				// Each push of main is answered as asked, and the release branch after it
				String kept = this.branches.get(branch);
				try {
					if ((kept != null) && !new Git(folder).holds(branch, kept)) {
						// Has what this has not, as another change's release took it
						this.rejected.add(branch);
						return new Answer(Release.PUSH_REJECTED, null);
					}
				} catch (RuntimeException ex) {
					throw new IllegalStateException(ex);
				}
				return this.keep(folder, branch);
			}
			String status = this.pushes.isEmpty() ? Release.PUSHED : this.pushes.remove(0);
			this.pushed.add(status);
			if (Release.NOT_CONNECTED.equals(status)) {
				this.connected = false;
			}
			if (Release.PUSHED.equals(status)) {
				this.kept.add(this.keep(folder, branch).address());
			}
			return new Answer(status, null);
		}

		private Answer keep(Path folder, String branch) {
			try {
				String commit = new Git(folder).commit(branch);
				this.branches.put(branch, commit);
				return new Answer(Release.PUSHED, commit);
			} catch (Git.GitException ex) {
				throw new IllegalStateException(ex);
			}
		}

		/**
		 * Whether the code's repository was deleted in AWS, until set up again.
		 */
		private volatile boolean gone = false;

		/**
		 * Answers for reading the release branch, before it is read as kept.
		 */
		private final List<String> lockReads = new java.util.concurrent.CopyOnWriteArrayList<>();

		/**
		 * Branches whose push was rejected.
		 */
		private final List<String> rejected = new java.util.concurrent.CopyOnWriteArrayList<>();

		/**
		 * Branches replaced.
		 */
		private final List<String> replaced = new java.util.concurrent.CopyOnWriteArrayList<>();

		/**
		 * Commit whose run is deploying.
		 */
		private volatile String deploying = null;

		@Override
		public Answer replace(Path folder, String branch) {
			if (this.gone) {
				return new Answer(Release.CODE_GONE, null);
			}
			this.replaced.add(branch);
			return this.keep(folder, branch);
		}

		@Override
		public String fetch(Path folder, String branch) {
			if (Git.MAIN.equals(branch)) {
				return this.fetch(folder);
			}
			String kept = this.branches.get(branch);
			if (!this.lockReads.isEmpty()) {
				// Not read, as asked
				return this.lockReads.remove(0);
			}
			if (this.gone) {
				return Release.NOT_SET_UP;
			} else if (kept == null) {
				return Release.NOT_FOUND;
			}
			try {
				Process process = new ProcessBuilder("git", "update-ref", "refs/remotes/codecommit/" + branch, kept)
						.directory(folder.toFile()).start();
				return (process.waitFor() == 0) ? Release.FETCHED : Release.FAILED;
			} catch (IOException | InterruptedException ex) {
				throw new IllegalStateException(ex);
			}
		}

		/**
		 * Prototype branches kept, with their commit.
		 */
		private final List<String> prototypes = new java.util.concurrent.CopyOnWriteArrayList<>();

		@Override
		public Answer pushPrototype(Path folder, String branch) {
			this.prototypes.add(branch + "@" + this.keep(folder, branch).address());
			return new Answer(Release.PUSHED, null);
		}

		@Override
		public String deleteBranch(Path folder, String branch, String expected) {
			String kept = this.branches.get(branch);
			if ((kept != null) && !kept.equals(expected)) {
				// Taken by another meanwhile, so never deleted
				return Release.PUSH_REJECTED;
			}
			this.deleted.add(branch);
			this.branches.remove(branch);
			return Release.DELETED;
		}

		@Override
		public Answer lease(Path folder, String branch, String expected) {
			if (this.gone) {
				return new Answer(Release.CODE_GONE, null);
			}
			if (!java.util.Objects.equals(this.branches.get(branch), expected)) {
				// Not as last seen, as another took it meanwhile
				this.rejected.add(branch);
				return new Answer(Release.PUSH_REJECTED, null);
			}
			this.replaced.add(branch);
			return this.keep(folder, branch);
		}

		@Override
		public Run run(Path folder, String commit, boolean start) {
			if (!start && (this.deploying != null) && this.deploying.equals(commit)) {
				return new Run(Release.RUN_RUNNING, Release.ACTION_DEPLOY);
			}
			if (start) {
				this.starts.incrementAndGet();
				return new Run(Release.RUN_RUNNING, null);
			}
			if (!this.progress.isEmpty()) {
				return this.progress.remove(0);
			}
			String status = this.runs.isEmpty() ? Release.RUN_SUCCEEDED : this.runs.remove(0);
			this.ran.add(status);
			if (Release.NOT_CONNECTED.equals(status)) {
				this.connected = false;
			}
			return new Run(status, null);
		}

		@Override
		public Answer deployed(Path folder, boolean isAsked) {
			this.asked.add(isAsked);
			return new Answer(Release.DEPLOYED, "https://live.example.com", isAsked && this.administratorNeeded);
		}

		@Override
		public String fetch(Path folder) {
			if (this.keptMain == null) {
				return Release.NOT_SET_UP;
			}
			try {
				Process process = new ProcessBuilder("git", "update-ref", Release.KEPT_MAIN, this.keptMain)
						.directory(folder.toFile()).start();
				return (process.waitFor() == 0) ? Release.FETCHED : Release.FAILED;
			} catch (IOException | InterruptedException ex) {
				throw new IllegalStateException(ex);
			}
		}
	}

	@Test
	public void goesLiveOnceConnectedInTheRegionChosen() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.ready();
		// Signed in as Release was pressed, then AWS's session ended
		live.connected = false;
		String main = this.git("rev-parse", "main").get(0);

		// Looks good, so secured, then waits for AWS
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "needs_aws", Release.NOT_CONNECTED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));
		assertTrue(live.ran.isEmpty(), "Nothing deployed yet");
		assertEquals(1, live.connects.get(), "AWS's sign in opened for the person");

		// Connected, so the Region is asked the first time
		live.connected = true;
		view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("needs_aws", Release.NO_REGION), Arrays.asList(view.outcome(), view.status()));
		this.write("pom.xml", "<project>" + ProjectTestPlugin.POM + "</project>\n");
		assertEquals(Release.Status.FAILED, this.release.chooseRegion(this.project, "not a region"));
		assertEquals(Release.Status.STARTED, this.release.chooseRegion(this.project, "eu-west-2"));
		assertTrue(Files.readString(this.project.resolve("pom.xml")).contains("<region>eu-west-2</region>"));
		assertEquals(List.of("Run the application in eu-west-2"), this.git("log", "-1", "--format=%s"));

		// Chosen, so it goes live
		assertEquals("running", this.release.view(this.project, PROJECT).outcome());
		this.runCaptured();
		assertEquals(List.of(Release.PUSHED, Release.PUSHED), live.pushed, "main before the release, then once live");
		assertEquals(List.of(Release.RUN_SUCCEEDED), live.ran);
		assertEquals("main", this.git("branch", "--show-current").get(0));
		// main kept as it was, then the release branch, which the pipeline deployed, then merged
		// once live, with where it is live, and kept
		assertEquals(main, live.kept.get(0));
		assertEquals(this.git("rev-parse", "main").get(0), live.kept.get(1));
		assertEquals(List.of(Change.RELEASE_BRANCH), live.deleted, "Removed where the code is kept");
		assertEquals(List.of("Live at https://live.example.com", "Go live with the change " + ID),
				this.git("log", "-2", "--first-parent", "--format=%s"));
		assertEquals(main, this.git("rev-parse", "HEAD~1^1").get(0));
		assertTrue(this.git("branch", "--list", Change.RELEASE_BRANCH).isEmpty());
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals("https://live.example.com", Release.liveAddress(this.project));

		// The Region stays chosen for the next change
		assertTrue(Release.isRegionChosen(new Git(this.project)));
	}

	@Test
	public void freeAccountPlanStopsUntilThePersonUpgrades() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.accounts.addAll(List.of(Release.FREE_ACCOUNT_PLAN, Release.FREE_ACCOUNT_PLAN));
		this.release.live(live);
		this.ready();

		// Stopped before anything is deployed, with no try used
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.FREE_ACCOUNT_PLAN, "1"),
				Arrays.asList(view.stage(), view.outcome(), view.status(), String.valueOf(view.attempt())));
		assertTrue(live.pushed.isEmpty(), "Nothing kept, so nothing deployed");
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));
		assertEquals(List.of(Release.FREE_ACCOUNT_PLAN), live.shown, "Billing shown, to upgrade");

		// Never checked again until the person says it is upgraded
		this.release.view(this.project, PROJECT);
		assertTrue(this.captured.isEmpty(), "No polling");
		assertEquals(1, live.checks.get());

		// Continued before upgrading, so told again
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("paused", Release.FREE_ACCOUNT_PLAN), Arrays.asList(view.outcome(), view.status()));
		assertEquals(2, live.checks.get());

		// Upgraded, so it goes live with its first try
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(3, live.checks.get());
		assertEquals(List.of(Release.RUN_SUCCEEDED), live.ran);
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void asksForTheRunningBudgetOnceAndNeverForcesIt() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.budgetNeeded = true;
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.BUDGET_NEEDED, "1"),
				Arrays.asList(view.stage(), view.outcome(), view.status(), String.valueOf(view.attempt())));
		assertTrue(live.pushed.isEmpty(), "Nothing kept, so nothing deployed");

		// Continued without one, so goes live, never asked again
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(1, live.budgetChecks.get());
	}

	@Test
	public void secretsNeededPauseUntilThePersonGivesThem() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		Release.Live.Need secret = new Release.Live.Need("google", "client-secret", "secret", "Google's client secret");
		Release.Live.Need file = new Release.Live.Need("apple", "key", "file", "Apple's key file");
		live.missing.addAll(List.of(secret, file));
		this.release.live(live);
		this.ready();

		// Paused before anything is deployed, the AI guiding the set up
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.SECRETS_NEEDED, "1"),
				Arrays.asList(view.stage(), view.outcome(), view.status(), String.valueOf(view.attempt())));
		assertTrue(live.pushed.isEmpty(), "Nothing kept, so nothing deployed");
		assertEquals(List.of(secret, file), Release.secretsNeeded(this.project));
		assertEquals(Release.secretsInstruction(List.of(secret, file)),
				this.instructions.get(this.instructions.size() - 1));

		// Carried on too soon, so paused again
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Release.SECRETS_NEEDED, this.release.view(this.project, PROJECT).status());

		// Only what is asked for, checked first
		assertEquals(Release.NOT_NEEDED,
				this.release.provideSecret(this.project, "google", "other", "x", null).status());
		assertEquals(new Release.Live.Saved(Release.NOT_VALID, "Nothing was typed"),
				this.release.provideSecret(this.project, "google", "client-secret", " ", null));
		assertEquals(new Release.Live.Saved(Release.NOT_VALID, "No file was given"),
				this.release.provideSecret(this.project, "apple", "key", null, null));
		assertTrue(live.saved.isEmpty(), "Nothing saved");

		// Typed, then the file, kept only while it is read
		assertEquals(Release.SAVED,
				this.release.provideSecret(this.project, "google", "client-secret", "typed-secret", null).status());
		assertEquals(List.of(file), Release.secretsNeeded(this.project), "Only what is left");
		assertEquals(new Release.Live.Saved(Release.NOT_VALID, "That is not the key file"), this.release
				.provideSecret(this.project, "apple", "key", null, "bad".getBytes(StandardCharsets.UTF_8)));
		assertEquals(Release.SAVED, this.release
				.provideSecret(this.project, "apple", "key", null, "KEY".getBytes(StandardCharsets.UTF_8)).status());
		assertEquals(List.of("google.client-secret=typed-secret", "apple.key=KEY"), live.saved);
		assertEquals(List.of(), Release.secretsNeeded(this.project));
		assertTrue(live.files.stream().noneMatch(Files::exists), "No file kept");
		assertFalse(Files.readString(this.project.resolve(Release.WORK_FOLDER).resolve(Release.PAUSE_FILE))
				.contains("typed-secret"), "Never written down");

		// All given, so it goes live with its first try
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(List.of(Release.RUN_SUCCEEDED), live.ran);
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void domainChosenFirstAtTheFirstRelease() throws Exception {
		List<String> asked = new ArrayList<>();
		List<String> purchases = new ArrayList<>();
		StandInLive live = new StandInLive() {

			private String kept = null;

			@Override
			public Domain domain(Path folder, String domain, boolean bring) {
				asked.add(domain + (bring ? " brought" : ""));
				if (domain == null) {
					return (this.kept == null) ? new Domain(Release.DOMAIN_NOT_CHOSEN, null, null, List.of())
							: new Domain(Release.DOMAIN_READY, this.kept, "https://" + this.kept, List.of());
				} else if (bring) {
					return new Domain(Release.DOMAIN_NAME_SERVERS, domain, null, List.of("ns-1.example.net"));
				} else if (domain.startsWith("unbought")) {
					return new Domain(Release.DOMAIN_NOT_BOUGHT, domain, null, List.of());
				}
				// Kept with the code, as the hosting reads it
				try {
					Path settings = folder.resolve("app/src/main/resources/officecloud/lambda.properties");
					Files.createDirectories(settings.getParent());
					Files.writeString(settings, "domain=" + domain + "\n");
				} catch (IOException ex) {
					throw new UncheckedIOException(ex);
				}
				this.kept = domain;
				return new Domain(Release.DOMAIN_READY, domain, "https://" + domain, List.of());
			}

			@Override
			public void showDomainPurchase(String domain) {
				purchases.add(domain);
			}
		};
		live.regionChosen = true;
		this.release.live(live);
		this.ready();

		// Not paused for it, so nothing chosen
		assertEquals(Release.NOT_NEEDED, this.release.chooseDomain(this.project, "buy", "bloom-shop.com").status());

		// Paused before anything is set up or deployed, the AI helping choose
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.DOMAIN_NEEDED, "1"),
				Arrays.asList(view.stage(), view.outcome(), view.status(), String.valueOf(view.attempt())));
		assertTrue(live.pushed.isEmpty(), "Nothing deployed");
		assertEquals(Release.DOMAIN_INSTRUCTION, this.instructions.get(this.instructions.size() - 1));

		// Only a choice it knows, with a domain to buy or bring
		assertEquals(Release.NOT_VALID, this.release.chooseDomain(this.project, "steal", "bloom-shop.com").status());
		assertEquals(Release.NOT_VALID, this.release.chooseDomain(this.project, "buy", " ").status());

		// Not bought yet, so where to buy it is shown
		assertEquals(Release.DOMAIN_NOT_BOUGHT,
				this.release.chooseDomain(this.project, "buy", "unbought.com").status());
		assertEquals(List.of("unbought.com"), purchases);

		// Brought, so its name servers to set, with nothing committed
		String head = this.git("rev-parse", "HEAD").get(0);
		Release.Live.Domain brought = this.release.chooseDomain(this.project, "bring", "brought.com");
		assertEquals(Arrays.asList(Release.DOMAIN_NAME_SERVERS, List.of("ns-1.example.net")),
				Arrays.asList(brought.status(), brought.nameServers()));
		assertEquals(head, this.git("rev-parse", "HEAD").get(0));

		// Bought, so committed with the code
		assertEquals(Release.DOMAIN_READY, this.release.chooseDomain(this.project, "buy", "bloom-shop.com").status());
		assertEquals(List.of("Publish at https://bloom-shop.com"), this.git("log", "-1", "--format=%s"));

		// Carried on, so it goes live with its first try
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(List.of(Release.RUN_SUCCEEDED), live.ran);
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(Arrays.asList("null", "unbought.com", "brought.com brought", "bloom-shop.com", "null"), asked);
	}

	@Test
	public void changesTheDomainOnceLive() throws Exception {
		assertFalse(Release.askDomain(this.project, true), "Not live, so its first release asks");
		List<String> given = new ArrayList<>();
		StandInLive live = new StandInLive() {

			private String kept = "old-shop.com";

			@Override
			public Domain domain(Path folder, String domain, boolean bring) {
				if (domain != null) {
					try {
						Path settings = folder.resolve("app/src/main/resources/officecloud/lambda.properties");
						Files.createDirectories(settings.getParent());
						Files.writeString(settings, "domain=" + domain + "\n");
					} catch (IOException ex) {
						throw new UncheckedIOException(ex);
					}
					this.kept = domain;
				}
				return new Domain(Release.DOMAIN_READY, this.kept, "https://" + this.kept, List.of());
			}

			@Override
			public List<String> servicesGiven(Path folder, String address) {
				given.add(address);
				return List.of("google");
			}
		};
		live.regionChosen = true;
		this.release.live(live);
		this.ready();

		// Asked again as the person wants to change it
		Path asked = this.project.resolve(".git").resolve("officeassistant-domain-asked");
		Files.writeString(asked, "");
		assertTrue(Release.isDomainAsked(this.project));
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Release.DOMAIN_NEEDED, this.release.view(this.project, PROJECT).status());

		// Kept as it is, so asked no more, with nothing committed
		String head = this.git("rev-parse", "HEAD").get(0);
		assertEquals("https://old-shop.com",
				this.release.chooseDomain(this.project, Release.KEEP_DOMAIN, null).address());
		assertFalse(Release.isDomainAsked(this.project));
		assertEquals(head, this.git("rev-parse", "HEAD").get(0));

		// Changed, so Google is given the new address before it goes live
		Files.writeString(asked, "");
		assertEquals(Release.DOMAIN_READY, this.release.chooseDomain(this.project, "buy", "new-shop.com").status());
		assertFalse(Release.isDomainAsked(this.project));
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("paused", Release.ADDRESS_CHANGED), Arrays.asList(view.outcome(), view.status()));
		assertEquals(Release.addressInstruction("https://new-shop.com", List.of("google")),
				this.instructions.get(this.instructions.size() - 1));
		assertTrue(live.pushed.isEmpty(), "Nothing deployed");

		// Told, so it goes live, asking once
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(List.of("https://new-shop.com"), given);
	}

	@Test
	public void followingShowsWhatThePipelineIsDoing() throws Exception {
		List<Release.View> shown = new ArrayList<>();
		StandInLive live = new StandInLive() {
			@Override
			public Run run(Path folder, String commit, boolean start) {
				Run run = super.run(folder, commit, start);
				shown.add(ReleaseTest.this.release.view(ReleaseTest.this.project, PROJECT));
				return run;
			}
		};
		live.regionChosen = true;
		live.progress.addAll(List.of(new Release.Live.Run(Release.RUN_NONE, null),
				new Release.Live.Run(Release.RUN_RUNNING, Release.ACTION_CHECK_VERSION),
				new Release.Live.Run(Release.RUN_RUNNING, Release.ACTION_DEPLOY),
				new Release.Live.Run(Release.RUN_RUNNING, Release.ACTION_DEPLOY, new Release.Parts(12, 30)),
				new Release.Live.Run(Release.RUN_RUNNING, Release.ACTION_DEPLOY)));
		this.release.live(live);
		this.release.following(Duration.ofMillis(1), Duration.ofMinutes(1));
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();

		// Seen as it moves on, each shown after it is read
		assertEquals(Arrays.asList(Release.DEPLOY_STARTING, Release.DEPLOY_STARTING, Release.DEPLOY_STARTING,
				Release.DEPLOY_VERSION, Release.DEPLOY_APPLICATION, Release.DEPLOY_APPLICATION,
				Release.DEPLOY_APPLICATION), shown.stream().map(Release.View::doing).toList());
		// Counted as one with keeping the code, the pipeline set up before
		assertEquals(List.of(new Release.Parts(1, 4), new Release.Parts(1, 4), new Release.Parts(1, 4),
				new Release.Parts(2, 4), new Release.Parts(3, 4), new Release.Parts(3, 4), new Release.Parts(3, 4)),
				shown.stream().map(Release.View::parts).toList());
		// The application's own parts, the last told staying when its log is not read
		assertEquals(Arrays.asList(null, null, null, null, null, new Release.Parts(12, 30), new Release.Parts(12, 30)),
				shown.stream().map(Release.View::deploying).toList());
		assertEquals(null, this.release.view(this.project, PROJECT).deploying(), "Not once live");
		assertEquals(1, live.starts.get(), "Started here, as a push starts none");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void goingLiveCountsItsStepsAsOne() throws Exception {
		List<Release.Parts> shown = new ArrayList<>();
		StandInLive live = new StandInLive() {
			@Override
			public SetUp setUp(Path folder, Release.Made made) {
				for (int done = 0; done <= 11; done++) {
					made.parts(done, 11);
					shown.add(ReleaseTest.this.release.view(ReleaseTest.this.project, PROJECT).parts());
				}
				return super.setUp(folder, made);
			}

			@Override
			public Answer push(Path folder, String branch) {
				shown.add(ReleaseTest.this.release.view(ReleaseTest.this.project, PROJECT).parts());
				return super.push(folder, branch);
			}

			@Override
			public Run run(Path folder, String commit, boolean start) {
				Run run = super.run(folder, commit, start);
				shown.add(ReleaseTest.this.release.view(ReleaseTest.this.project, PROJECT).parts());
				return run;
			}
		};
		live.regionChosen = true;
		live.operations = Release.OPERATIONS_NONE;
		live.progress.addAll(List.of(new Release.Live.Run(Release.RUN_RUNNING, Release.ACTION_CHECK_VERSION),
				new Release.Live.Run(Release.RUN_RUNNING, Release.ACTION_DEPLOY)));
		this.release.live(live);
		this.release.following(Duration.ofMillis(1), Duration.ZERO);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());

		// The pipeline's 11 parts, then keeping the code and the pipeline's 3 steps, as one count of 15
		assertTrue(shown.stream().allMatch((parts) -> (parts != null) && (parts.of() == 15)), "One count: " + shown);
		assertEquals(new Release.Parts(0, 15), shown.get(0));
		assertEquals(new Release.Parts(11, 15), shown.get(11));
		assertEquals(new Release.Parts(14, 15), shown.get(shown.size() - 1));
		for (int i = 1; i < shown.size(); i++) {
			assertTrue(shown.get(i).done() >= shown.get(i - 1).done(), "Never back: " + shown);
		}
	}

	@Test
	public void startsTheRunWhenThePushDidNot() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.progress.addAll(List.of(new Release.Live.Run(Release.RUN_NONE, null),
				new Release.Live.Run(Release.RUN_NONE, null)));
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(1, live.starts.get(), "Started once");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void setsUpThePipelineWithNothingAsked() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.operations = Release.OPERATIONS_NONE;
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(1, live.setUps.get());
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void upgradesAnOlderPipelineWithNothingAsked() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.operations = Release.OPERATIONS_OLDER;
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(1, live.setUps.get());
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void newerPipelineWaitsForOfficeAssistantToBeUpdated() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.operations = Release.OPERATIONS_NEWER;
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Arrays.asList("paused", Release.OPERATIONS_NEWER), Arrays.asList(
				this.release.view(this.project, PROJECT).outcome(), this.release.view(this.project, PROJECT).status()));

		// Never changed, so waits again until updated
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Release.OPERATIONS_NEWER, this.release.view(this.project, PROJECT).status());
		assertEquals(0, live.setUps.get());
		assertTrue(live.pushed.isEmpty());
	}

	@Test
	public void pipelineNotSetUpIsLookedIntoThenTriedAgain() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.operations = Release.OPERATIONS_NONE;
		live.setUpAnswers.addAll(List.of(Release.SET_UP_FAILED, Release.SET_UP_FAILED));
		this.release.live(live);
		this.ready();

		int handedBack = live.handedBack.get();

		// Not set up, so the AI looks into why, and the person waits
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.SET_UP_FAILED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(1, live.investigations.get());
		assertEquals(Release.investigateInstruction(ID, "Repository: Repository named shop already exists", true),
				this.instructions.get(this.instructions.size() - 1));
		assertTrue(this.instructions.get(this.instructions.size() - 1).contains(Release.KEEP_CODE),
				"Never has the person delete their code");
		assertTrue(live.pushed.isEmpty());
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0), "Release kept");
		assertTrue(live.windowGiven, "The person has the web window while paused, to change it in AWS");

		// Tried again, and looked into again
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Release.SET_UP_FAILED, this.release.view(this.project, PROJECT).status());
		assertEquals(2, live.setUps.get());
		assertEquals(2, live.investigations.get());
		assertEquals(1, live.investigationsEnded.get(), "Ended as tried again");
		assertTrue(live.windowGiven, "Given again, as looked into again");

		assertEquals(handedBack + 2, live.handedBack.get(), "Handed back as each run started, then given again");

		// Changed by the person, so set up, then live, and the web window handed back
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(3, live.setUps.get());
		assertEquals(2, live.investigationsEnded.get());
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertFalse(live.windowGiven, "Handed back once live");
		assertEquals(handedBack + 4, live.handedBack.get(), "As tried again, and once live");
	}

	@Test
	public void pipelineNotReadIsLookedIntoThenTriedAgain() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.operations = Release.FAILED;
		this.release.live(live);
		this.ready();

		// Deleted by the person in AWS, so not read, which releasing again can not
		// mend, so the AI looks into why, and the person waits, no try used
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.SET_UP_FAILED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(1, live.investigations.get());
		assertEquals(Release.investigateInstruction(ID, "Stack shop-operations is DELETE_FAILED", true),
				this.instructions.get(this.instructions.size() - 1));
		assertEquals(0, live.setUps.get());
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0), "Release kept");
		assertTrue(live.windowGiven, "The person has the web window while paused, to change it in AWS");

		// Finished deleting by the person, so set up again, then live
		live.operations = Release.OPERATIONS_NONE;
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(1, live.investigationsEnded.get(), "Ended as tried again");
		assertEquals(1, live.setUps.get());
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void pipelineNotSetUpIsLookedIntoWithoutTheConsole() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.operations = Release.OPERATIONS_NONE;
		live.investigates = Release.NOT_INVESTIGATING;
		live.setUpAnswers.add(Release.SET_UP_FAILED);
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Release.SET_UP_FAILED, this.release.view(this.project, PROJECT).status());
		String instruction = this.instructions.get(this.instructions.size() - 1);
		assertEquals(Release.investigateInstruction(ID, "Repository: Repository named shop already exists", false),
				instruction);
		assertTrue(instruction.contains("console is not there"), instruction);
	}

	@Test
	public void pipelineNotSetUpCancelledEndsLookingIntoIt() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.operations = Release.OPERATIONS_NONE;
		live.setUpAnswers.add(Release.SET_UP_FAILED);
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Release.Status.CANCELLING, this.release.cancel(this.project, PROJECT));
		this.runCaptured();
		assertEquals("cancelled", this.release.view(this.project, PROJECT).outcome());
		assertEquals(1, live.investigationsEnded.get());
	}

	@Test
	public void noBuildImageThriceGoesBack() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.addAll(List.of(Release.IMAGE_NOT_FOUND, Release.IMAGE_NOT_FOUND, Release.IMAGE_NOT_FOUND));
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Arrays.asList("went_back", Release.IMAGE_NOT_FOUND), Arrays.asList(
				this.release.view(this.project, PROJECT).outcome(), this.release.view(this.project, PROJECT).status()));
		this.assertTakenBack();
	}

	@Test
	public void deployFailingOnceTriesTheRunAgain() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.add(Release.DEPLOY_FAILED);
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(List.of(Release.DEPLOY_FAILED, Release.RUN_SUCCEEDED), live.ran);
		assertEquals(1, live.starts.get());
		assertEquals(1, this.git("rev-list", "--merges", "main").size(), "Merged once");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void asksAboutTheAdministratorTheFirstTime() throws Exception {
		StandInLive live = this.goneLive();
		assertEquals(List.of(true), live.asked, "Asked the first time, with the full sign in");
		assertFalse(Release.deployed(this.project).isAdministratorNeeded());
		assertTrue(Files.readString(this.project.resolve(Release.WORK_FOLDER).resolve(Release.ADMINISTRATOR_FILE))
				.contains("\"ways\":[\"google\",\"password\"]"), "Kept with the ways of signing in found for");
	}

	@Test
	public void asksAboutTheAdministratorAgainOnceTheWaysChange() throws Exception {
		Path administrator = this.project.resolve(Release.WORK_FOLDER).resolve(Release.ADMINISTRATOR_FILE);
		Release.Deployed added = new Release.Deployed("https://live.example.com", false);
		List<String> both = List.of("google", "password");
		assertTrue(Release.isAdministratorAsked(administrator, null, both), "The first time");

		// Added by password, so not asked while the ways are the same
		Files.createDirectories(administrator.getParent());
		Files.writeString(administrator, "{\"version\":1,\"needed\":false,\"ways\":[\"google\",\"password\"]}");
		assertFalse(Release.isAdministratorAsked(administrator, added, both));
		assertFalse(Release.isAdministratorAsked(administrator, added, null), "Ways not read change nothing");

		// Signing in by password taken away, so its administrator may no longer sign in
		assertTrue(Release.isAdministratorAsked(administrator, added, List.of("google")));

		// Still needed, so asked whatever the ways
		assertTrue(Release.isAdministratorAsked(administrator, new Release.Deployed("https://live.example.com", true),
				both));

		// Kept before the ways were, so asked once to keep them
		Files.writeString(administrator, "{\"version\":1,\"needed\":false}");
		assertTrue(Release.isAdministratorAsked(administrator, added, both));
		assertFalse(Release.isAdministratorAsked(administrator, added, null));
	}

	/**
	 * Makes a commit on main, kept in AWS as an upgrade would, apart from main
	 * here.
	 *
	 * @return The commit.
	 */
	private String keptInAws(String path, String content) throws Exception {
		String on = this.git("branch", "--show-current").get(0);
		this.git("stash", "--include-untracked", "--quiet");
		this.git("switch", "--quiet", "--create", "upgrade", "main");
		this.write(path, content);
		this.commit("Upgrade");
		String commit = this.git("rev-parse", "HEAD").get(0);
		this.git("switch", "--quiet", on);
		this.git("branch", "--quiet", "-D", "upgrade");
		this.git("stash", "pop", "--quiet");
		return commit;
	}

	@Test
	public void takesInMainKeptInAwsAsTheReleaseStarts() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.keptMain = this.keptInAws("UPGRADE.md", "Upgraded\n");
		this.release.live(live);
		this.ready();

		// main moved on to it, and merged into the change, so released from it
		assertEquals(live.keptMain, this.git("rev-parse", "main").get(0));
		assertTrue(this.git("log", "--format=%s", "change/" + ID)
				.contains("Take in main, which moved on while the change " + ID + " was made"));
		assertEquals(live.keptMain, this.git("merge-base", "main", Change.RELEASE_BRANCH).get(0));
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals("Upgraded\n", this.read("UPGRADE.md"));
	}

	@Test
	public void mainKeptInAwsThatCanNotBeTakenInIsJoinedByTheAi() throws Exception {
		StandInLive live = new StandInLive();
		live.keptMain = this.keptInAws("pom.xml", "<project><!-- upgraded --></project>\n");
		this.release.live(live);
		this.ai = (instruction) -> new Release.Turn(null, "Done.");
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("tests", "went_back", Release.JOINING_MAIN),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertTrue(this.instructions.isEmpty(), "Nothing asked of the release's AI");

		// Back to prototyping, with the merge of main left open where it conflicts
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0));
		Git git = new Git(this.project);
		assertTrue(git.isMerging());
		assertEquals(List.of("pom.xml"), git.conflicted());
		Change change = new Change(null, Person.of("jsmith", "Jo Smith", "assistant"), () -> "claude",
				Clock.systemUTC());
		assertEquals(new Change.View("prototyping", ID, false, true), change.view(this.project));

		// The AI is asked to join them, then say what changed for the person to try
		String prompt = Change.joiningPrompt(this.project);
		assertTrue(prompt.contains("\n- pom.xml"), prompt);
		assertTrue(prompt.contains("tell the person, in plain words, what changed on main"), prompt);

		// Not released until joined and tried
		assertEquals(Release.Status.JOINING, this.release.start(this.project, PROJECT));

		// Marks left, so not kept, and still joining
		assertNull(change.keepPrompt(this.project, new Change.Prompt(Instant.now(), prompt, "Partly.")));
		assertTrue(git.isMerging());

		// Joined, so kept as a prompt, ending the merge
		this.write("pom.xml", "<project><!-- orders --><!-- upgraded --></project>\n");
		assertEquals("0003", change.keepPrompt(this.project, new Change.Prompt(Instant.now(), prompt, "Joined.")));
		assertFalse(git.isMerging());
		assertEquals(List.of("Prompt 0003 of the change " + ID + ", joining main"),
				this.git("log", "-1", "--format=%s"));
		assertEquals(live.keptMain, this.git("rev-parse", "HEAD^2").get(0), "main taken in");
		assertEquals(new Change.View("prototyping", ID, false, false), change.view(this.project));
		assertTrue(this.git("status", "--porcelain").isEmpty());
	}

	/**
	 * Keeps the code in AWS, as once the release pipeline is set up.
	 */
	private void pipelineOnMain() throws Exception {
		boolean changed = !this.git("status", "--porcelain").isEmpty();
		if (changed) {
			this.git("stash", "--include-untracked", "--quiet");
		}
		this.git("switch", "--quiet", "main");
		this.write(Release.PIPELINE_FILE,
				"{\"version\":1,\"region\":\"eu-west-2\",\"repository\":\"shop\",\"operations\":1}\n");
		this.git("add", Release.PIPELINE_FILE);
		this.commit("Keep the code and its release pipeline in eu-west-2");
		this.git("switch", "--quiet", "change/" + ID);
		if (changed) {
			this.git("stash", "pop", "--quiet");
		}
	}

	@Test
	public void prototypeKeptInAwsAfterEachPrompt() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		Change change = new Change(null, Person.of("jsmith", "Jo Smith", "assistant"), () -> "claude",
				Clock.systemUTC()).pushWith(this.release::pushPrototype);

		// Not kept in AWS yet, so only here
		this.write("Orders.java", "orders\n");
		assertEquals("0003", change.keepPrompt(this.project, new Change.Prompt(Instant.now(), "Orders.", "Done.")));
		this.runCaptured();
		assertTrue(live.prototypes.isEmpty());

		// Kept in AWS, so each prompt's commit is kept there too
		this.pipelineOnMain();
		this.write("Orders.java", "orders, sorted\n");
		assertEquals("0004", change.keepPrompt(this.project, new Change.Prompt(Instant.now(), "Sort.", "Done.")));
		this.runCaptured();
		assertEquals(List.of("change/" + ID + "@" + this.git("rev-parse", "HEAD").get(0)), live.prototypes);

		// Not connected, so kept with a later prompt
		live.connected = false;
		this.write("Orders.java", "orders, sorted again\n");
		assertEquals("0005", change.keepPrompt(this.project, new Change.Prompt(Instant.now(), "Again.", "Done.")));
		this.runCaptured();
		assertEquals(1, live.prototypes.size());
	}

	@Test
	public void prototypeTakesInWhatWentLiveOnceConnected() throws Exception {
		StandInLive live = new StandInLive();
		live.connected = false;
		this.release.live(live).syncingEvery(Duration.ZERO);
		this.pipelineOnMain();
		live.keptMain = this.keptInAws("UPGRADE.md", "Upgraded\n");
		String change = this.git("rev-parse", "HEAD").get(0);
		int started = this.after.get();

		// Not connected, then busy, so nothing yet
		this.release.syncPrototype(this.project, () -> false);
		live.connected = true;
		this.release.syncPrototype(this.project, () -> true);
		this.runCaptured();
		assertEquals(change, this.git("rev-parse", "HEAD").get(0));

		// Connected and not busy, so taken in, and the application started again with it
		this.release.syncPrototype(this.project, () -> false);
		this.runCaptured();
		assertEquals(live.keptMain, this.git("rev-parse", "main").get(0));
		assertEquals(List.of("Take in main, which moved on while the change " + ID + " was made"),
				this.git("log", "-1", "--format=%s"));
		assertEquals(change, this.git("rev-parse", "HEAD^1").get(0));
		assertEquals("Upgraded\n", this.read("UPGRADE.md"));
		assertEquals(started + 1, this.after.get());

		// Once only after starting
		live.keptMain = this.keptInAws("UPGRADE.md", "Upgraded again\n");
		this.release.syncPrototype(this.project, () -> false);
		this.runCaptured();
		assertEquals("Upgraded\n", this.read("UPGRADE.md"));
	}

	@Test
	public void prototypeLeftJoiningWhenWhatWentLiveConflicts() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live).syncingEvery(Duration.ZERO);
		this.pipelineOnMain();
		live.keptMain = this.keptInAws("pom.xml", "<project><!-- upgraded --></project>\n");
		this.release.syncPrototype(this.project, () -> false);
		this.runCaptured();
		Git git = new Git(this.project);
		assertTrue(git.isMerging(), "Left for the AI to join");
		assertEquals(List.of("pom.xml"), git.conflicted());
		assertEquals(Release.Status.JOINING, this.release.start(this.project, PROJECT));
	}

	/**
	 * Keeps a release branch in AWS for another change, as another computer
	 * releasing it would.
	 */
	private String anotherRelease(StandInLive live, String other) throws Exception {
		String base = this.git("rev-parse", "main").get(0);
		String lock = this.git("-c", "user.name=Other", "-c", "user.email=other@example.com", "commit-tree",
				base + "^{tree}", "-p", base, "-m", "Release the change " + other + "\n\n" + Change.RELEASE_CHANGE
						+ ": " + other).get(0);
		live.branches.put(Change.RELEASE_BRANCH, lock);
		return lock;
	}

	@Test
	public void anotherReleaseIsAskedAboutThenTakenOver() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		String other = "2026-12-01T08-00-00Z";
		this.anotherRelease(live, other);

		// Asked first, so nothing starts
		assertEquals(Release.Status.RELEASE_HELD, this.release.start(this.project, PROJECT, true, false));
		Release.Held held = this.release.held();
		assertEquals(Arrays.asList(other, null, false, live.branches.get(Change.RELEASE_BRANCH), "tests"),
				Arrays.asList(held.id(), held.summary(), held.isDeploying(), held.commit(), held.stage()));
		assertNotNull(held.person(), "Who started it, so the person can ask them");
		assertNotNull(held.started(), "When it was started");
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0));

		// Released in its place, taking the release branch
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT, true, true));
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "ready"), Arrays.asList(view.stage(), view.outcome()));
		assertEquals(Change.RELEASE_BRANCH, live.replaced.get(0), "Taken as the release started");
		assertEquals(this.git("rev-parse", Change.RELEASE_BRANCH).get(0), live.branches.get(Change.RELEASE_BRANCH),
				"Each stage kept");
		assertEquals(ID, this.git("log", "--format=%(trailers:key=" + Change.RELEASE_CHANGE + ",valueonly)",
				Change.RELEASE_BRANCH).stream().filter((line) -> !line.isBlank()).findFirst().orElse(null),
				"Named this change");
	}

	@Test
	public void lockTakenBetweenAskingAndTakingGoesBackLeavingTheOther() throws Exception {
		String other = "2026-12-01T08-00-00Z";
		java.util.concurrent.atomic.AtomicReference<String> theirs = new java.util.concurrent.atomic.AtomicReference<>();
		StandInLive live = new StandInLive() {
			@Override
			public Answer lease(Path folder, String branch, String expected) {
				if (theirs.get() == null) {
					// Another computer took it the moment after it was found free
					try {
						theirs.set(ReleaseTest.this.anotherRelease(this, other));
					} catch (Exception ex) {
						throw new IllegalStateException(ex);
					}
				}
				return super.lease(folder, branch, expected);
			}
		};
		this.release.live(live);
		this.pipelineOnMain();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("tests", "went_back", Release.RELEASE_TAKEN),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(theirs.get(), live.branches.get(Change.RELEASE_BRANCH), "Theirs never replaced");
		assertTrue(live.deleted.isEmpty(), "Theirs never let go");
		assertTrue(live.replaced.isEmpty());
	}

	@Test
	public void anotherReleaseIsTakenOnlyAsThePersonWasShown() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		this.anotherRelease(live, "2026-12-01T08-00-00Z");
		assertEquals(Release.Status.RELEASE_HELD, this.release.start(this.project, PROJECT, true, false));

		// Taken by yet another change after the person was shown the first, so asked again
		String later = this.anotherRelease(live, "2026-12-01T09-00-00Z");
		assertEquals(Release.Status.RELEASE_HELD, this.release.start(this.project, PROJECT, true, true));
		assertEquals("2026-12-01T09-00-00Z", this.release.held().id());
		assertEquals(later, live.branches.get(Change.RELEASE_BRANCH), "Not what the person chose to replace");
		assertTrue(live.replaced.isEmpty());
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0));

		// Taken once chosen as shown
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT, true, true));
		this.runCaptured();
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome());
		assertEquals(this.git("rev-parse", Change.RELEASE_BRANCH).get(0), live.branches.get(Change.RELEASE_BRANCH));
	}

	@Test
	public void releaseBranchNotReadIsNeverTakenAsFree() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		this.anotherRelease(live, "2026-12-01T08-00-00Z");
		live.lockReads.add(Release.FAILED);
		assertEquals(Release.Status.RELEASE_NOT_READ, this.release.start(this.project, PROJECT, true, true));
		assertTrue(live.replaced.isEmpty());
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0));
	}

	@Test
	public void releaseBranchNotReadOnceRefusedIsNeverReplaced() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		String other = "2026-12-01T08-00-00Z";
		java.util.concurrent.atomic.AtomicReference<String> theirs = new java.util.concurrent.atomic.AtomicReference<>();
		this.ai = (instruction) -> {
			if (instruction.contains("the clean code stage") && (theirs.get() == null)) {
				// Taken, then not read as the push is refused
				try {
					theirs.set(this.anotherRelease(live, other));
				} catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
				live.lockReads.add(Release.FAILED);
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		// Not known whose it is, so kept with the next stage, never replaced
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome());
		assertEquals(theirs.get(), live.branches.get(Change.RELEASE_BRANCH), "Theirs never replaced");
		assertEquals(List.of(Change.RELEASE_BRANCH), live.replaced, "Only taken as the release started");
		assertTrue(live.deleted.isEmpty());
	}

	@Test
	public void mainNotKeptOnceLiveHoldsTheReleaseBranchUntilKept() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		this.release.live(live);
		this.ready();
		// Kept before the release branch, then not once live
		live.pushes.addAll(List.of(Release.PUSHED, Release.PUSH_FAILED));
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertTrue(live.deleted.isEmpty(), "Held, so no release goes live without this change");
		assertTrue(live.branches.containsKey(Change.RELEASE_BRANCH));
		Path left = Release.letGoFile(this.project);
		assertTrue(Files.exists(left));

		// Connected again, so main is kept, then the release branch let go
		this.release.letGoLeft(this.project, new Git(this.project));
		assertEquals(List.of(Release.PUSHED, Release.PUSH_FAILED, Release.PUSHED), live.pushed);
		assertEquals(this.git("rev-parse", "main").get(0), live.branches.get(Git.MAIN));
		assertEquals(List.of(Change.RELEASE_BRANCH), live.deleted);
		assertFalse(Files.exists(left));
	}

	@Test
	public void mainMovedInAwsWhileGoingLiveIsTakenNotPushed() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		this.release.live(live);
		this.pipelineOnMain();
		this.ready();
		// Another change went live, having taken the release branch, then let it go
		live.keptMain = this.git("-c", "user.name=Other", "-c", "user.email=other@example.com", "commit-tree",
				"main^{tree}", "-p", "main", "-m", "Theirs").get(0);
		live.pushes.add(Release.PUSH_REJECTED);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "went_back", Release.RELEASE_TAKEN),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertTrue(live.ran.isEmpty(), "Never deployed");
		assertEquals(List.of(Release.PUSH_REJECTED), live.pushed, "main never moved from here");
		assertFalse(live.branches.containsKey(Change.RELEASE_BRANCH), "Its own release branch let go");
	}

	@Test
	public void releaseBranchLeftWhileNotConnectedIsLetGoOnceConnected() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		this.ai = (instruction) -> {
			// Signed out of AWS as the tests are written, which then go back
			live.connected = false;
			return new Release.Turn(null, "Done.");
		};
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("went_back", this.release.view(this.project, PROJECT).outcome());
		assertTrue(live.deleted.isEmpty());
		Path left = Release.letGoFile(this.project);
		assertTrue(Files.exists(left), "Let go once connected");

		live.connected = true;
		this.release.letGoLeft(this.project, new Git(this.project));
		assertEquals(List.of(Change.RELEASE_BRANCH), live.deleted);
		assertFalse(live.branches.containsKey(Change.RELEASE_BRANCH));
		assertFalse(Files.exists(left));
	}

	@Test
	public void goneLiveNeverLetsGoOfAnothersReleaseBranch() throws Exception {
		String other = "2026-12-01T08-00-00Z";
		java.util.concurrent.atomic.AtomicReference<String> theirs = new java.util.concurrent.atomic.AtomicReference<>();
		StandInLive live = new StandInLive() {
			@Override
			public Run run(Path folder, String commit, boolean start) {
				if (!start && (theirs.get() == null)) {
					// Taken by another computer while this one deployed
					try {
						theirs.set(ReleaseTest.this.anotherRelease(this, other));
					} catch (Exception ex) {
						throw new IllegalStateException(ex);
					}
				}
				return super.run(folder, commit, start);
			}
		};
		live.regionChosen = true;
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertTrue(live.deleted.isEmpty(), "Theirs never let go");
		assertEquals(theirs.get(), live.branches.get(Change.RELEASE_BRANCH));
		assertFalse(Files.exists(Release.letGoFile(this.project)));
	}

	@Test
	public void sameChangesReleaseCarriesOnWithNothingAsked() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		this.anotherRelease(live, ID);
		this.ready();
		assertNull(this.release.held());
	}

	@Test
	public void goingBackLetsGoOfTheReleaseBranch() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		List<Release.View> shown = new ArrayList<>();
		this.ai = (instruction) -> {
			shown.add(this.release.view(this.project, PROJECT));
			return new Release.Turn(null, "Done.");
		};
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("tests", "went_back"), Arrays.asList(view.stage(), view.outcome()));
		assertEquals(List.of(Change.RELEASE_BRANCH), live.replaced, "Taken as it started");
		assertTrue(shown.stream().allMatch((during) -> during.parts() == null),
				"Taking the release branch is no step of going live");
		assertEquals(List.of(Change.RELEASE_BRANCH), live.deleted, "Let go, for another to take");
		assertFalse(live.branches.containsKey(Change.RELEASE_BRANCH));
	}

	@Test
	public void anotherReleaseDeployingIsNeverTakenOver() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		live.deploying = this.anotherRelease(live, "2026-12-01T08-00-00Z");
		assertEquals(Release.Status.RELEASE_DEPLOYING, this.release.start(this.project, PROJECT, true, true));
		assertTrue(live.replaced.isEmpty());
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0));
	}

	@Test
	public void releaseTakenByAnotherGoesBackLeavingItsLock() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.pipelineOnMain();
		String other = "2026-12-01T08-00-00Z";
		this.ai = (instruction) -> {
			if (instruction.contains("the clean code stage")) {
				// Taken while the change is made again cleanly
				try {
					this.anotherRelease(live, other);
				} catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("clean_code", "went_back", Release.RELEASE_TAKEN),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(List.of(Change.RELEASE_BRANCH), live.rejected);
		assertTrue(live.deleted.isEmpty(), "The other's release branch is left");
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0));
	}

	@Test
	public void codeDeletedInAwsIsMadeAgainAsItGoesLive() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		this.release.live(live);
		this.pipelineOnMain();
		live.gone = true;
		this.ready();
		int setUps = live.setUps.get();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(setUps + 1, live.setUps.get(), "Made again");
		assertFalse(live.gone);
	}

	@Test
	public void codeKeptInAwsConnectsBeforeReleasing() throws Exception {
		StandInLive live = new StandInLive();
		live.connected = false;
		this.release.live(live);
		this.pipelineOnMain();

		// Connected first, so the latest code is taken in
		assertEquals(Release.Status.NOT_CONNECTED, this.release.start(this.project, PROJECT));
		assertEquals(1, live.connects.get(), "AWS's sign in opened");
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0), "Still prototyping");

		// Connected, so it starts
		live.connected = true;
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		this.runCaptured();
	}

	@Test
	public void pullMainMovesMainForward() throws Exception {
		StandInLive live = new StandInLive();
		live.keptMain = this.keptInAws("UPGRADE.md", "Upgraded\n");
		this.release.live(live);
		this.git("stash", "--include-untracked", "--quiet");
		this.git("switch", "--quiet", "main");
		this.release.pullMain(this.project);
		assertEquals(live.keptMain, this.git("rev-parse", "main").get(0));
		assertEquals("Upgraded\n", this.read("UPGRADE.md"));

		// Nothing new, so nothing changes
		this.release.pullMain(this.project);
		assertEquals(live.keptMain, this.git("rev-parse", "main").get(0));

		// Nothing kept, so main is left as it is
		live.keptMain = null;
		this.release.pullMain(this.project);
		assertEquals(List.of("Upgrade"), this.git("log", "-1", "--format=%s", "main"));
	}

	@Test
	public void noFreePlanLeftStopsUntilThePersonContinues() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.accounts.add(Release.NO_FREE_PLAN_LEFT);
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Arrays.asList("paused", Release.NO_FREE_PLAN_LEFT), Arrays.asList(
				this.release.view(this.project, PROJECT).outcome(), this.release.view(this.project, PROJECT).status()));
		assertEquals(List.of(Release.NO_FREE_PLAN_LEFT), live.shown, "CloudFront shown");
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void accountCheckedOnlyBeforeFirstLive() throws Exception {
		// Not known, so the deploy decides, as before
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(1, live.checks.get());
	}

	@Test
	public void cancelledWhileWaitingForAwsKeepsTheCleanChange() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		this.ready();
		// Signed in as Release was pressed, then AWS's session ended
		live.connected = false;
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("needs_aws", this.release.view(this.project, PROJECT).outcome());
		assertEquals(Release.Status.CANCELLING, this.release.cancel(this.project, PROJECT));
		this.runCaptured();
		assertEquals("cancelled", this.release.view(this.project, PROJECT).outcome());
		this.assertTakenBack();
	}

	@Test
	public void asksForTheFirstAdministratorOnceLive() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.administratorNeeded = true;
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(new Release.Deployed("https://live.example.com", true), Release.deployed(this.project));

		// Only the ways the application has
		assertEquals(new Release.Live.Ways(Release.READ, live.ways), this.release.administratorWays(this.project));

		// Checked, then added, and not asked again
		Map<String, String> weak = Map.of("user.username", "owner", "user.password", "short");
		assertEquals(new Release.Live.Added(Release.NOT_VALID, "Password: Use at least 12 characters"),
				this.release.addAdministrator(this.project, "password", weak));
		assertTrue(Release.deployed(this.project).isAdministratorNeeded(), "Still needed");
		Map<String, String> typed = Map.of("user.username", "owner", "user.password", "a-long-password");
		assertEquals(Release.ADDED, this.release.addAdministrator(this.project, "password", typed).status());
		assertEquals(new Release.Deployed("https://live.example.com", false), Release.deployed(this.project));
		assertEquals(List.of("owner:a-long-password"), live.administrators);

		// Another at any time, signing in through the web window
		assertEquals(Release.OPENED, this.release.openSignIn(this.project, "google"));
		assertEquals(List.of("https://live.example.com/api/auth/login/google"), live.opened);
		assertEquals(Release.NOT_SIGNED_IN, this.release.addAdministrator(this.project, "google", Map.of()).status());
		live.cookies = "session=other";
		assertEquals(Release.NOT_SIGNED_IN, this.release.addAdministrator(this.project, "google", Map.of()).status());
		live.cookies = "session=live";
		assertEquals(Release.ADDED, this.release.addAdministrator(this.project, "google", Map.of()).status());
		assertEquals(List.of("owner:a-long-password", "google"), live.administrators);

		// Only a way it has
		assertEquals(Release.NO_SUCH_WAY, this.release.addAdministrator(this.project, "apple", Map.of()).status());
		assertEquals(Release.NO_SUCH_WAY, this.release.openSignIn(this.project, "password"), "Typed, not signed in");
		assertFalse(Files.readString(this.project.resolve(".release/administrator.json")).contains("a-long-password"),
				"Never written down");
		assertFalse(Files.readString(this.project.resolve(Release.LIVE_FILE)).contains("a-long-password"),
				"Never committed");
	}

	@Test
	public void noAdministratorUntilLive() throws Exception {
		StandInLive live = new StandInLive();
		this.release.live(live);
		assertEquals(Release.NOT_DEPLOYED, this.release.administratorWays(this.project).status());
		assertEquals(Release.NOT_DEPLOYED, this.release.addAdministrator(this.project, "password",
				Map.of("user.username", "owner", "user.password", "a-long-password")).status());
		assertEquals(Release.NOT_DEPLOYED, this.release.openSignIn(this.project, "google"));
		assertTrue(live.administrators.isEmpty());
	}

	@Test
	public void sessionEndingPausesUntilConnectedAgain() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.add(Release.NOT_CONNECTED);
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.NOT_CONNECTED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		// Kept already, so waits on the release branch main holds
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));
		assertEquals("going_live", Release.reached(new Git(this.project)).stage().id());
		assertEquals("paused", this.release.view(this.project, PROJECT).outcome(), "Waits while not connected");
		assertEquals(1, live.connects.get(), "AWS's sign in opened again");
		assertTrue(this.captured.isEmpty());

		// Connected again, so it carries on, with its next try
		live.connected = true;
		view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("running", "2"), Arrays.asList(view.outcome(), String.valueOf(view.attempt())));
		this.runCaptured();
		assertEquals(List.of(Release.NOT_CONNECTED, Release.RUN_SUCCEEDED), live.ran);
		assertEquals(0, live.starts.get(), "The pipeline already ran it");
		assertEquals(1, this.git("rev-list", "--merges", "main").size(), "Merged once");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void notConnectedToKeepAgainPausesOnTheReleaseBranch() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.add(Release.NOT_CONNECTED);
		live.pushes.addAll(List.of(Release.PUSHED, Release.NOT_CONNECTED));
		this.release.live(live);
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("paused", this.release.view(this.project, PROJECT).outcome());

		// Connected again, but signed out as the code is kept again
		live.connected = true;
		this.release.view(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.NOT_CONNECTED, "3"),
				Arrays.asList(view.stage(), view.outcome(), view.status(), String.valueOf(view.attempt())));
		assertEquals(List.of(Release.PUSHED, Release.NOT_CONNECTED), live.pushed);

		// Waits on the release branch main holds, so found again after a restart
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));
		assertEquals("going_live", Release.reached(new Git(this.project)).stage().id());

		// Connected again, so it carries on and goes live
		live.connected = true;
		this.release.view(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(1, this.git("rev-list", "--merges", "main").size(), "Merged once");
	}

	@Test
	public void codeNotKeptTakesMainBackThenGoesBack() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.pushes.addAll(List.of(Release.PUSH_FAILED, Release.PUSH_FAILED, Release.PUSH_FAILED));
		this.release.live(live);
		this.ready();
		String main = this.git("rev-parse", "main").get(0);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "went_back", Release.PUSH_FAILED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(3, live.pushed.size(), "Three tries");
		assertTrue(live.ran.isEmpty(), "Nothing kept, so nothing deployed");
		assertEquals(main, this.git("rev-parse", "main").get(0), "main taken back");
		this.assertTakenBack();
	}

	@Test
	public void pipelineKeptOnMainOnceSetUp() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.operations = Release.OPERATIONS_NONE;
		live.pipeline = new Release.Live.Pipeline("eu-west-2", "shop", 1);
		this.release.live(live);
		this.ready();
		String main = this.git("rev-parse", "main").get(0);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());

		// Committed on main before main was kept, so goes with the code
		assertEquals(main, this.git("rev-parse", live.kept.get(0) + "~1").get(0));
		assertEquals(List.of("Keep the code and its release pipeline in eu-west-2"),
				this.git("log", "-1", "--format=%s", live.kept.get(0)));
		assertEquals(live.pipeline, Release.pipeline(new Git(this.project)));
		assertEquals("{\"version\":1,\"region\":\"eu-west-2\",\"repository\":\"shop\",\"operations\":1}\n",
				this.read(Release.PIPELINE_FILE));

		// Committed once, on main, not on the release branch, which was made before it
		assertEquals(1, this.git("log", "--format=%s", "main", "--", Release.PIPELINE_FILE).size());
	}

	@Test
	public void stoppedOnceMergedFinishesGoingLive() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		this.release.live(live);
		this.ready();
		// Signed in as Release was pressed, then AWS's session ended
		live.connected = false;
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("needs_aws", this.release.view(this.project, PROJECT).outcome());

		// Stopped once live and merged, before the release branch was removed
		this.git("switch", "-q", "main");
		this.git("-c", "user.name=Person", "-c", "user.email=person@example.com", "merge", "-q", "--no-ff", "-m",
				"Go live with the change " + ID, Change.RELEASE_BRANCH);
		this.git("switch", "-q", Change.RELEASE_BRANCH);
		assertEquals("going_live", Release.reached(new Git(this.project)).stage().id());

		// Connected, so it ends, merged once, and the release branch removed
		live.connected = true;
		this.release.view(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertEquals(1, this.git("rev-list", "--merges", "main").size(), "Merged once");
		assertTrue(this.git("branch", "--list", Change.RELEASE_BRANCH).isEmpty());
		assertEquals(List.of(Change.RELEASE_BRANCH), live.deleted);
	}

	@Test
	public void deployFailingThriceGoesBack() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.addAll(List.of(Release.DEPLOY_FAILED, Release.DEPLOY_FAILED, Release.DEPLOY_FAILED));
		this.release.live(live);
		this.ready();
		String main = this.git("rev-parse", "main").get(0);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "went_back", Release.DEPLOY_FAILED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(3, live.ran.size(), "Three tries");
		assertEquals(2, live.starts.get(), "Run again for each try after the first");

		// main never held it, so nothing is undone, and the release branch is removed where kept
		assertEquals(main, this.git("rev-parse", "main").get(0));
		assertTrue(live.kept.stream().allMatch(main::equals), "Only main as it was kept");
		assertEquals(List.of(Change.RELEASE_BRANCH), live.deleted);
		this.assertTakenBack();
	}

	@Test
	public void goingBackLeavesMainAsLiveAfterEveryTry() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.addAll(List.of(Release.DEPLOY_FAILED, Release.DEPLOY_FAILED));
		this.release.live(live);
		this.ready();
		String main = this.git("rev-parse", "main").get(0);
		this.lookedIntoAs(Release.IN_AWS);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Release.IN_AWS, this.release.view(this.project, PROJECT).status());
		String deployed = live.branches.get(Change.RELEASE_BRANCH);

		// Added to while paused, so the release branch is kept again on Try again
		this.write("tried.txt", "Tried while paused");
		this.lookedIntoAs(Release.IN_CHANGE);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "went_back"), Arrays.asList(view.stage(), view.outcome()));
		assertTrue(this.git("rev-list", "--merges", "main").isEmpty(), "Never merged");
		assertTrue(live.deleted.contains(Change.RELEASE_BRANCH), "Removed where kept");
		assertNotNull(deployed);

		// main as live, so the change is taken in again with nothing to undo
		assertEquals(main, this.git("rev-parse", "main").get(0));
		this.assertTakenBack();
	}

	/**
	 * Has the AI give its reason when asked to look into a failed try.
	 */
	@Test
	public void pipelineMadeAgainAfterADeployFailedRunsByItself() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.add(Release.DEPLOY_FAILED);
		this.release.live(live);
		this.ready();
		this.lookedIntoAs(Release.IN_AWS);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Release.IN_AWS, this.release.view(this.project, PROJECT).status());

		// The person removed the pipeline, so it is made again, and runs main as kept
		live.operations = Release.OPERATIONS_NONE;
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(1, live.setUps.get(), "Made again");
		assertEquals(0, live.starts.get(), "Never a second run behind the one the pipeline started");
		assertEquals(List.of(Release.DEPLOY_FAILED, Release.RUN_SUCCEEDED), live.ran);
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	private void lookedIntoAs(String reason) {
		this.ai = (instruction) -> {
			if (instruction.contains(Release.GOING_LIVE_FILE)) {
				this.write(Release.WORK_FOLDER + "/" + Release.GOING_LIVE_FILE, "{\"reason\":\"" + reason + "\"}");
				return new Release.Turn(null, "Looked into it.");
			}
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
	}

	@Test
	public void deployFailingInAwsPausesWithoutUsingATry() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.add(Release.DEPLOY_FAILED);
		this.release.live(live);
		this.ready();
		this.lookedIntoAs(Release.IN_AWS);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "paused", Release.IN_AWS, "1"),
				Arrays.asList(view.stage(), view.outcome(), view.status(), String.valueOf(view.attempt())));
		String instruction = this.instructions.get(this.instructions.size() - 1);
		assertEquals(Release.lookIntoInstruction(ID, 1, Release.DEPLOY_FAILED, null, false), instruction);
		assertTrue(instruction.contains(Release.KEEP_CODE), "Never has the person delete their code");
		assertTrue(instruction.contains(Release.SNAPSHOT_BUILD_IMAGE), "A missing development package is the build image");
		assertTrue(view.said().contains("Looked into it."), "The person sees what it found");
		assertFalse(Files.exists(this.project.resolve(Release.WORK_FOLDER).resolve(Release.GOING_LIVE_FILE)));
		assertEquals(Change.RELEASE_BRANCH, this.git("branch", "--show-current").get(0));

		// Changed in AWS, so tried again, still the first try
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(List.of(Release.DEPLOY_FAILED, Release.RUN_SUCCEEDED), live.ran);
		assertEquals(1, live.starts.get(), "Run again, as the failed run is of the same commit");
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
		assertTrue(this.adviceEnded.get() > 0, "The advice ends as going live does");
	}

	@Test
	public void deployFailingInTheChangeGoesBackAtOnce() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.runs.add(Release.DEPLOY_FAILED);
		this.release.live(live);
		this.ready();
		this.lookedIntoAs(Release.IN_CHANGE);
		String main = this.git("rev-parse", "main^{tree}").get(0);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("going_live", "went_back", Release.DEPLOY_FAILED),
				Arrays.asList(view.stage(), view.outcome(), view.status()));
		assertEquals(1, live.ran.size(), "No more tries");
		assertEquals(main, this.git("rev-parse", "main^{tree}").get(0), "Undone on main");
	}

	@Test
	public void pushFailingInAwsPauses() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.pushes.add(Release.PUSH_FAILED);
		this.release.live(live);
		this.ready();
		this.lookedIntoAs(Release.IN_AWS);
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals(Arrays.asList("paused", Release.IN_AWS), Arrays.asList(
				this.release.view(this.project, PROJECT).outcome(), this.release.view(this.project, PROJECT).status()));
		assertTrue(this.instructions.get(this.instructions.size() - 1).contains("Keeping the code"));
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void advisesWhileGoingLive() throws Exception {
		StandInLive live = new StandInLive();
		live.regionChosen = true;
		live.accounts.add(Release.FREE_ACCOUNT_PLAN);
		this.release.live(live);
		assertEquals(Release.NOT_GOING_LIVE, this.release.advise(PROJECT, "How do I sign in?"), "Not yet going live");
		this.ready();
		this.release.start(this.project, PROJECT);
		this.runCaptured();

		// The AI guided the person by itself at the pause
		assertEquals(Release.accountInstruction(Release.FREE_ACCOUNT_PLAN),
				this.instructions.get(this.instructions.size() - 1));

		// Then follows on with their question
		this.ai = (instruction) -> new Release.Turn(null, "Press Upgrade plan, at the top of Billing.");
		assertNull(this.release.advise(PROJECT, "Where is the upgrade button?"));
		long waited = System.currentTimeMillis();
		while (this.release.view(this.project, PROJECT).advising()) {
			assertTrue(System.currentTimeMillis() - waited < 10_000, "Answered");
			Thread.sleep(10);
		}
		assertEquals(Release.adviceInstruction("Where is the upgrade button?", "paused", Release.FREE_ACCOUNT_PLAN,
				null), this.instructions.get(this.instructions.size() - 1));
		Release.View view = this.release.view(this.project, PROJECT);
		assertTrue(view.said().contains("Press Upgrade plan, at the top of Billing."), String.valueOf(view.said()));
		assertEquals(Arrays.asList("paused", Release.FREE_ACCOUNT_PLAN), Arrays.asList(view.outcome(), view.status()),
				"Advice changes nothing");
	}

	@Test
	public void goesBackWhenTheFixesChangeTooMuch() throws Exception {
		this.release = this.release(new ReleaseSettings(ReleaseSettings.DEFAULT_WARN_LINES,
				ReleaseSettings.DEFAULT_FOLLOW_UP, 2));
		this.ready();
		this.fix("web/src/page.tsx", "one\n", "0003");
		this.release.review(this.project, PROJECT);
		this.runCaptured();
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome(), "Within the limit");

		// Too much in all, so it is got right before releasing again, with nothing lost
		this.fix("web/src/page.tsx", "one\ntwo\nthree\n", "0004");
		this.release.review(this.project, PROJECT);
		this.runCaptured();
		Release.View back = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "went_back", Release.TOO_MANY_FIXES),
				Arrays.asList(back.stage(), back.outcome(), back.status()));
		assertEquals(3, this.checked.get(), "Not checked");
		this.assertTakenBack();
		assertEquals("one\ntwo\nthree\n", this.read("web/src/page.tsx"));
	}

	@Test
	public void goesBackWhenAFixStillFailsItsChecks() throws Exception {
		this.ready();
		this.fix("web/src/page.tsx", "broken\n", "0003");
		this.checks = false;
		this.ai = (instruction) -> new Release.Turn(null, "I tried.");
		this.release.review(this.project, PROJECT);
		this.runCaptured();

		// The AI is asked to make it pass twice more
		assertEquals(4, this.instructions.size());
		assertEquals(Release.instruction(Release.Stage.REVIEW, ID, Release.CHECK_FAILED), this.instructions.get(2));
		assertTrue(this.instructions.get(3).contains("final review"), this.instructions.get(3));
		Release.View back = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "went_back", Release.CHECK_FAILED),
				Arrays.asList(back.stage(), back.outcome(), back.status()));
		this.assertTakenBack();
		assertEquals("broken\n", this.read("web/src/page.tsx"), "Kept to try again");
	}

	@Test
	public void goesBackWithTheFixesWhenTheSecurityStageFails() throws Exception {
		this.ready();
		this.fix("web/src/page.tsx", "kinder words\n", "0003");
		this.release.review(this.project, PROJECT);
		this.runCaptured();
		this.ai = (instruction) -> new Release.Turn(null, "I attacked nothing.");
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View back = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("security", "went_back", Release.NO_REPORT),
				Arrays.asList(back.stage(), back.outcome(), back.status()));
		this.assertTakenBack();
		assertEquals("kinder words\n", this.read("web/src/page.tsx"), "The fix is kept");
	}

	@Test
	public void checksAFixLeftUncheckedBeforeCarryingOn() throws Exception {
		this.ready();
		assertEquals(Release.Status.NOT_RELEASING, this.release.review(this.folder.resolve("none"), PROJECT));
		this.fix("web/src/page.tsx", "kinder words\n", "0003");

		// OfficeAssistant stopped before checking it, so it is not yet secured
		this.release = this.release();
		assertEquals(Release.Status.NOT_REVIEWED, this.release.start(this.project, PROJECT));
		assertEquals("running", this.release.view(this.project, PROJECT).outcome(), "Checked once seen");
		this.runCaptured();
		assertEquals("ready", this.release.view(this.project, PROJECT).outcome());

		// A fix being made is not secured either
		this.write("web/src/page.tsx", "being changed\n");
		assertEquals(Release.Status.NOT_REVIEWED, this.release.start(this.project, PROJECT));
		this.git("checkout", "HEAD", "--", "web/src/page.tsx");
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		this.runCaptured();
		assertEquals("live", this.release.view(this.project, PROJECT).outcome());
	}

	@Test
	public void pausesCheckingAFixAndCarriesOn() throws Exception {
		this.ready();
		this.fix("web/src/page.tsx", "broken\n", "0003");
		this.checks = false;
		this.ai = (instruction) -> new Release.Turn("signed_out", null);
		this.release.review(this.project, PROJECT);
		this.runCaptured();

		// Paused, even after a restart, keeping the fix
		this.release = this.release();
		Release.View paused = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", 2, "paused", "signed_out"),
				Arrays.asList(paused.stage(), paused.attempt(), paused.outcome(), paused.status()));
		assertEquals(Release.Status.NOT_RELEASING, this.release.review(this.project, PROJECT));
		Change change = new Change(null, Person.of("jsmith", "Jo Smith", "assistant"), () -> "claude",
				Clock.systemUTC());
		assertNull(change.keepPrompt(this.project, new Change.Prompt(Instant.now(), "More.", "No.")),
				"No fix while paused");

		// Carried on, it passes, back in final review
		this.checks = true;
		this.ai = (instruction) -> {
			assertTrue(instruction.endsWith(Release.CARRY_ON), instruction);
			return new Release.Turn(null, "Done.");
		};
		assertEquals(Release.Status.STARTED, this.release.start(this.project, PROJECT));
		this.runCaptured();
		Release.View ready = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "ready"), Arrays.asList(ready.stage(), ready.outcome()));
	}

	@Test
	public void cancelsCheckingAPausedFix() throws Exception {
		this.ready();
		this.fix("web/src/page.tsx", "broken\n", "0003");
		this.checks = false;
		this.ai = (instruction) -> new Release.Turn("billing", null);
		this.release.review(this.project, PROJECT);
		this.runCaptured();
		assertEquals("paused", this.release.view(this.project, PROJECT).outcome());
		assertEquals(Release.Status.CANCELLING, this.release.cancel(this.project, PROJECT));
		this.runCaptured();
		assertEquals("cancelled", this.release.view(this.project, PROJECT).outcome());
		this.assertTakenBack();
	}

	@Test
	public void pausesTheSecurityStageAfterFinalReviewThenCancels() throws Exception {
		this.ready();
		this.ai = (instruction) -> new Release.Turn("signed_out", null);
		this.release.start(this.project, PROJECT);
		this.runCaptured();

		// Paused, even after a restart
		this.release = this.release();
		Release.View paused = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("security", "paused", "signed_out"),
				Arrays.asList(paused.stage(), paused.outcome(), paused.status()));
		assertEquals(Release.Status.NOT_RELEASING, this.release.review(this.project, PROJECT));

		// Cancelled, keeping the change made again cleanly
		assertEquals(Release.Status.CANCELLING, this.release.cancel(this.project, PROJECT));
		this.runCaptured();
		Release.View cancelled = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("security", "cancelled"), Arrays.asList(cancelled.stage(), cancelled.outcome()));
		this.assertTakenBack();
	}

	/**
	 * Releases the change to final review, made again cleanly.
	 */
	private void ready() throws Exception {
		this.ai = (instruction) -> {
			this.passStage(instruction);
			return new Release.Turn(null, "Done.");
		};
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		assertEquals(Arrays.asList("review", "ready"), Arrays.asList(view.stage(), view.outcome()));
	}

	/**
	 * Makes a fix in final review, kept with its prompt as OfficeAssistant keeps
	 * it.
	 */
	private void fix(String path, String content, String prompt) throws Exception {
		this.write(path, content);
		this.write("changes/" + ID + "/" + prompt + ".json", "{ \"version\": 1 }\n");
		this.commit("Prompt " + prompt);
	}

	/**
	 * Asserts the change went back to prototyping from final review, or after,
	 * with the change made again cleanly and its fixes.
	 */
	private void assertTakenBack() throws Exception {
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0));
		assertEquals(List.of("Take the release candidate of the change " + ID + " back to prototyping"),
				this.git("log", "-1", "--format=%s"));
		assertTrue(this.git("branch", "--list", Change.RELEASE_BRANCH).isEmpty(), "No release branch");
		assertTrue(this.git("status", "--porcelain").isEmpty(), "Nothing left of the run");
		assertFalse(Files.exists(this.project.resolve(".release")));
		assertNull(Release.reached(new Git(this.project)));
		// The change made again cleanly, with its tests and history
		assertEquals("orders\n", this.read("tests/orders.spec.ts"));
		assertTrue(Files.exists(this.project.resolve("changes/" + ID + "/release.json")));
		assertFalse(this.read("AGENTS.md").contains("being released"), "Prototyping's guidance again");
		assertFalse(this.release.isRunning());
	}

	/**
	 * Checks the change went back to prototyping, as it was before the run, with
	 * what was tried kept.
	 */
	private void assertAsItWas() throws Exception {
		assertEquals("change/" + ID, this.git("branch", "--show-current").get(0));
		assertEquals("Keep what was tried of the change " + ID + " before its release",
				this.git("log", "-1", "--format=%s").get(0));
		assertTrue(this.git("branch", "--list", Change.RELEASE_BRANCH).isEmpty(), "No release branch");
		assertTrue(this.git("status", "--porcelain").isEmpty(), "Nothing left of the run");
		assertFalse(Files.exists(this.project.resolve(".release")));
		assertFalse(Files.exists(this.project.resolve("tests/orders.spec.ts")));
		assertEquals("<project><!-- orders --></project>\n", this.read("pom.xml"));
		assertEquals("{\"usage\":\"page\"}\n", this.read("changes/" + ID + "/0002.usage.jsonl"));
		assertNull(Release.reached(new Git(this.project)));
		assertEquals(1, this.after.get(), "The application started again");
		assertFalse(this.release.isRunning());
	}

	/**
	 * Does what passes the stage an instruction asks for.
	 */
	private void passStage(String instruction) {
		if (instruction.contains("the tests stage")) {
			this.write("tests/orders.spec.ts", "orders\n");
		} else if (instruction.contains("the clean code stage")) {
			this.madeAgain.forEach((path, content) -> {
				if (content.isEmpty()) {
					try {
						Files.deleteIfExists(this.project.resolve(path));
					} catch (IOException ex) {
						throw new RuntimeException(ex);
					}
				} else {
					this.write(path, content);
				}
			});
			this.write("changes/" + ID + "/release.json", "{ \"version\": 1, \"summary\": \"Cake orders.\" }");
		} else {
			this.write("changes/" + ID + "/security.json", NOTHING_FOUND);
		}
	}

	/**
	 * Releases the change, saying it looks good in final review, so it is
	 * attacked, and goes live.
	 */
	private void releaseAll() {
		this.release.start(this.project, PROJECT);
		this.runCaptured();
		Release.View view = this.release.view(this.project, PROJECT);
		if ("review".equals(view.stage()) && "ready".equals(view.outcome())) {
			this.release.start(this.project, PROJECT);
			this.runCaptured();
		}
	}

	private void runCaptured() {
		while (!this.captured.isEmpty()) {
			this.captured.remove(0).run();
		}
	}

	private static tools.jackson.databind.JsonNode json(String json) {
		return tools.jackson.databind.json.JsonMapper.builder().build().readTree(json);
	}

	/**
	 * Puts an order in the key value store's seed data on <code>main</code>, as
	 * live, with the change started from it.
	 */
	private void releasedStore() throws Exception {
		this.git("switch", "--quiet", "main");
		this.write("seed/store/data.json", "{ \"order-1\": { \"status\": \"paid\", \"total\": \"12.50\" } }\n");
		this.commitOnly("seed/store", "Go live with the store");
		this.git("switch", "--quiet", "change/" + ID);
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "rebase", "--quiet", "main");
	}

	/**
	 * Changes the key value store's seed data while prototyping.
	 */
	private void prototypeStore(String content) throws Exception {
		this.write("seed/store/data.json", content);
		this.commitOnly("seed/store", "Prompt 0003");
	}

	/**
	 * Commits only a path, leaving what else is not yet committed.
	 */
	private void commitOnly(String path, String message) throws Exception {
		this.git("add", path);
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "--quiet", "--message",
				message);
	}

	private void write(String path, String content) {
		try {
			Path file = this.project.resolve(path);
			Files.createDirectories(file.getParent());
			Files.writeString(file, content);
		} catch (IOException ex) {
			throw new RuntimeException(ex);
		}
	}

	private String read(String path) {
		try {
			return Files.readString(this.project.resolve(path));
		} catch (IOException ex) {
			throw new RuntimeException(ex);
		}
	}

	private List<String> trailers(String... range) throws Exception {
		return new Git(this.project).trailers(Release.TRAILER, range);
	}

	private boolean isAncestor(String commit, String of) throws Exception {
		return this.run("merge-base", "--is-ancestor", commit, of) == 0;
	}

	private void commit(String message) throws Exception {
		this.git("add", "--all");
		this.git("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "--quiet", "--message",
				message);
	}

	private List<String> git(String... arguments) throws IOException, InterruptedException {
		List<String> output = new ArrayList<>();
		int exit = this.run(output, arguments);
		assertEquals(0, exit, String.join("\n", output));
		return output;
	}

	private int run(String... arguments) throws IOException, InterruptedException {
		return this.run(new ArrayList<>(), arguments);
	}

	private int run(List<String> lines, String... arguments) throws IOException, InterruptedException {
		List<String> command = new ArrayList<>(List.of("git"));
		command.addAll(List.of(arguments));
		ProcessBuilder builder = new ProcessBuilder(command).directory(this.project.toFile()).redirectErrorStream(true);
		builder.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
		builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
		Process process = builder.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		process.waitFor(30, TimeUnit.SECONDS);
		lines.addAll(output.lines().toList());
		assertNotNull(output);
		return process.exitValue();
	}

}
