package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.build.mcp.Seeding;

/**
 * Tests {@link Projects}, with a stand in for seeding.
 *
 * @author Daniel Sagenschneider
 */
public class ProjectsTest {

	@TempDir
	Path work;

	@TempDir
	Path home;

	/**
	 * Folders the MCP server was started in.
	 */
	private final List<Path> mcp = new CopyOnWriteArrayList<>();

	/**
	 * Writes a project, as seeding does.
	 */
	static void project(Path work, String name) throws Exception {
		Path folder = work.resolve(name);
		Files.createDirectories(folder.resolve("app"));
		Files.writeString(folder.resolve("pom.xml"), "<project><modules><module>app</module></modules></project>");
		Files.writeString(folder.resolve("app/pom.xml"),
				"<project><build><plugins><plugin><artifactId>officebuild-maven-plugin</artifactId>"
						+ "<configuration><application>" + name + "</application></configuration>"
						+ "</plugin></plugins></build></project>");
	}

	/**
	 * Stand in for seeding, writing the project.
	 */
	private static Seeding.Status seed(Path work, String name) {
		try {
			project(work, name);
			return Seeding.Status.SEEDED;
		} catch (Exception ex) {
			return Seeding.Status.FAILED;
		}
	}

	private Projects projects(Projects.Seeder seeder) {
		return new Projects(this.work, this.home, seeder, this.mcp::add);
	}

	private static Projects.View waitWhileSeeding(Projects projects) throws InterruptedException {
		long giveUp = System.currentTimeMillis() + 5000;
		Projects.View view = projects.view();
		while ("seeding".equals(view.state()) && (System.currentTimeMillis() < giveUp)) {
			Thread.sleep(10);
			view = projects.view();
		}
		return view;
	}

	@Test
	public void seedsTheFirstProjectWithItsDefaultName() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		Projects projects = this.projects((work, name) -> {
			try {
				release.await(5, TimeUnit.SECONDS);
			} catch (InterruptedException ex) {
				return Seeding.Status.FAILED;
			}
			return seed(work, name);
		});

		// Seeding, so nothing to work on yet
		Projects.View seeding = projects.view();
		assertEquals("seeding", seeding.state());
		assertNull(seeding.active());
		assertNull(projects.getActive());

		// Ready once seeded, with the MCP server in it
		release.countDown();
		Projects.View ready = waitWhileSeeding(projects);
		assertEquals("ready", ready.state());
		assertEquals(Projects.DEFAULT_NAME, ready.active());
		assertEquals(List.of(Projects.DEFAULT_NAME), ready.projects());
		assertFalse(ready.named(), "Only the first project, so the projects are not listed yet");
		assertEquals(List.of(this.work.resolve(Projects.DEFAULT_NAME)), this.mcp);
		assertEquals(Projects.DEFAULT_NAME, Files.readString(this.home.resolve(Projects.ACTIVE_FILE)));
	}

	@Test
	public void seedsOnlyOnce() throws Exception {
		project(this.work, "cake-orders");
		Projects projects = this.projects((work, name) -> {
			throw new AssertionError("Should not seed, as there is a project");
		});
		Projects.View view = projects.view();
		assertEquals("ready", view.state());
		assertEquals("cake-orders", view.active());
		assertTrue(view.named());
		assertEquals(List.of(this.work.resolve("cake-orders")), this.mcp);

		// The MCP server is started only when the project changes
		projects.view();
		assertEquals(1, this.mcp.size());
	}

	@Test
	public void seedsNoneWhileAProjectHasNoPomForAMoment() throws Exception {
		project(this.work, "cake-orders");
		Files.createDirectories(this.work.resolve("cake-orders/.git"));
		Files.delete(this.work.resolve("cake-orders/pom.xml"));
		Projects projects = this.projects((work, name) -> {
			throw new AssertionError("Should not seed, as the project is still there");
		});
		assertEquals("seeding", projects.view().state(), "Waits for its files");
	}

	@Test
	public void listsOnlyApplications() throws Exception {
		project(this.work, "cake-orders");
		Files.createDirectories(this.work.resolve("default")); // left empty by an earlier version
		Files.createDirectories(this.work.resolve(".seeding-other"));
		Files.writeString(this.work.resolve("notes.txt"), "Not a project");
		assertEquals(List.of("cake-orders"), this.projects(ProjectsTest::seed).list());
	}

	@Test
	public void firstProjectFailsThenIsTriedAgain() throws Exception {
		Projects projects = this.projects((work, name) -> Seeding.Status.UNPACK_FAILED);
		Projects.View failed = waitWhileSeeding(projects);
		assertEquals("failed", failed.state());
		assertEquals("unpack_failed", failed.reason());
		assertEquals("failed", projects.view().state(), "Not tried again until asked");

		projects.retry();
		assertEquals("failed", waitWhileSeeding(projects).state(), "Tried again, and failed again");
		assertTrue(this.mcp.isEmpty());
	}

	@Test
	public void startsANewProjectAndWorksOnIt() throws Exception {
		project(this.work, "cake-orders");
		Projects projects = this.projects(ProjectsTest::seed);
		projects.view();
		assertEquals(Seeding.Status.SEEDED, projects.start("flower-shop"));
		Projects.View view = waitWhileSeeding(projects);
		assertEquals("flower-shop", view.active());
		assertEquals(List.of("cake-orders", "flower-shop"), view.projects());
		assertEquals(List.of(this.work.resolve("cake-orders"), this.work.resolve("flower-shop")), this.mcp);
	}

	@Test
	public void newProjectRefused() throws Exception {
		project(this.work, "cake-orders");
		Projects projects = this.projects(ProjectsTest::seed);
		assertEquals(Seeding.Status.NAME_NOT_VALID, projects.start("Flower Shop"));
		assertEquals(Seeding.Status.NAME_NOT_VALID, projects.start(null));
		assertEquals(Seeding.Status.ALREADY_EXISTS, projects.start("cake-orders"));
	}

	@Test
	public void worksOnAnotherProject() throws Exception {
		project(this.work, "cake-orders");
		project(this.work, "flower-shop");
		Projects projects = this.projects(ProjectsTest::seed);
		assertEquals("cake-orders", projects.view().active());
		assertTrue(projects.activate("flower-shop"));
		assertEquals("flower-shop", projects.getActive());
		assertFalse(projects.activate("missing"));
		assertFalse(projects.activate("../flower-shop"));
		assertEquals(List.of(this.work.resolve("cake-orders"), this.work.resolve("flower-shop")), this.mcp);

		// Kept for the next start
		assertEquals("flower-shop", this.projects(ProjectsTest::seed).getActive());
	}

	@Test
	public void deletesAProjectThenWorksOnTheNext() throws Exception {
		project(this.work, "cake-orders");
		project(this.work, "flower-shop");
		Files.createDirectories(this.work.resolve("flower-shop/.git/objects"));
		Files.writeString(this.work.resolve("flower-shop/.git/objects/pack"), "read only");
		this.work.resolve("flower-shop/.git/objects/pack").toFile().setReadOnly();
		List<String> left = new CopyOnWriteArrayList<>();
		Projects projects = new Projects(this.work, this.home, ProjectsTest::seed, new Projects.McpFolder() {

			@Override
			public void workIn(Path folder) {
				ProjectsTest.this.mcp.add(folder);
			}

			@Override
			public void leave() {
				left.add(String.valueOf(ProjectsTest.this.mcp.get(ProjectsTest.this.mcp.size() - 1).getFileName()));
			}
		});
		projects.view();
		assertTrue(projects.activate("flower-shop"));

		// Left before it is deleted, then the next is worked on
		assertTrue(projects.delete("flower-shop"));
		assertEquals(List.of("flower-shop"), left);
		assertFalse(Files.exists(this.work.resolve("flower-shop")));
		assertFalse(Files.exists(this.home.resolve(Projects.ACTIVE_FILE)), "The one kept is gone");
		Projects.View view = projects.view();
		assertEquals("cake-orders", view.active());
		assertEquals(List.of("cake-orders"), view.projects());
		assertEquals(this.work.resolve("cake-orders"), this.mcp.get(this.mcp.size() - 1));

		// Only a project is deleted
		assertFalse(projects.delete("missing"));
		assertFalse(projects.delete("../cake-orders"));
		assertTrue(Files.exists(this.work.resolve("cake-orders")));
	}

	@Test
	public void deletesTheLastProjectSoTheFirstIsSeededAgain() throws Exception {
		Projects projects = this.projects(ProjectsTest::seed);
		waitWhileSeeding(projects);
		assertEquals(Seeding.Status.RENAMED, projects.rename(Projects.DEFAULT_NAME, "cake-orders"));
		assertTrue(projects.delete("cake-orders"));
		Projects.View view = waitWhileSeeding(projects);
		assertEquals("ready", view.state());
		assertEquals(Projects.DEFAULT_NAME, view.active());
		assertEquals(List.of(Projects.DEFAULT_NAME), view.projects());
		assertFalse(view.named(), "Starting again");
		assertEquals(this.work.resolve(Projects.DEFAULT_NAME), this.mcp.get(this.mcp.size() - 1));
	}

	@Test
	public void renamesTheFirstProject() throws Exception {
		Projects projects = this.projects(ProjectsTest::seed);
		waitWhileSeeding(projects);
		assertEquals(Seeding.Status.RENAMED, projects.rename(Projects.DEFAULT_NAME, "cake-orders"));
		Projects.View view = projects.view();
		assertEquals("cake-orders", view.active());
		assertEquals(List.of("cake-orders"), view.projects());
		assertTrue(view.named(), "Named, so the projects are listed");
		assertEquals(List.of(this.work.resolve(Projects.DEFAULT_NAME), this.work.resolve("cake-orders")), this.mcp);
	}

	@Test
	public void renameRefused() throws Exception {
		project(this.work, "cake-orders");
		Projects projects = this.projects(ProjectsTest::seed);
		assertEquals(Seeding.Status.NAME_NOT_VALID, projects.rename("cake-orders", "Cake Orders"));
		assertEquals(Seeding.Status.NOT_FOUND, projects.rename("missing", "flower-shop"));
	}


	/**
	 * Projects following their changes, with questions of the test's own.
	 */
	private Projects projectsWithChanges() throws Exception {
		Path questions = this.home.resolve("questions.json");
		Files.writeString(questions, QuestionsTest.QUESTIONS);
		Change change = new Change(new Questions(questions.toString(), this.home),
				Person.of("jsmith", "Jo Smith", "assistant"), () -> "mock", java.time.Clock.systemUTC());
		return new Projects(this.work, this.home, ProjectsTest::seed, this.mcp::add, change);
	}

	@Test
	public void theFirstProjectStartsWithItsQuestions() throws Exception {
		Projects projects = this.projectsWithChanges();
		Projects.View view = waitWhileSeeding(projects);
		assertEquals("ready", view.state());
		assertEquals("new", view.change().stage());
		assertTrue(Files.isRegularFile(this.work.resolve(Projects.DEFAULT_NAME).resolve("changes")
				.resolve(view.change().id()).resolve(Change.QUESTIONS_FILE)));
		assertNull(projects.takeRequirements(), "None written yet");
	}

	@Test
	public void renamedFromTheAnswerOnceTheRequirementsAreWritten() throws Exception {
		Projects projects = this.projectsWithChanges();
		String id = waitWhileSeeding(projects).change().id();

		// A project of that name already, so the next is used
		project(this.work, "cake-orders");

		Path requirements = this.work.resolve(Projects.DEFAULT_NAME).resolve("changes").resolve(id)
				.resolve(Change.REQUIREMENTS_FILE);
		Files.writeString(requirements, "{ \"version\": 1, \"set\": \"project\", \"summary\": \"Cake orders.\", "
				+ "\"answers\": [ { \"id\": \"business\", \"question\": \"Asked\", \"answer\": \"We bake.\" }, "
				+ "{ \"id\": \"name\", \"question\": \"Asked\", \"answer\": \"Cake Orders!\" } ] }");
		Change.Requirements taken = projects.takeRequirements();
		assertEquals("Cake Orders!", taken.name());

		// Renamed, with the MCP server working in it, and building starts
		Projects.View view = projects.view();
		assertEquals("cake-orders-2", view.active());
		assertEquals(new Change.View("prototyping", id, true), view.change());
		assertEquals(this.work.resolve("cake-orders-2"), this.mcp.get(this.mcp.size() - 1));

		// The application's new name committed, so the first prompt holds only its own
		Path renamed = this.work.resolve("cake-orders-2");
		assertEquals("Take the application's name from main\nRename the application to cake-orders-2",
				git(renamed, "log", "-2", "--format=%s"));
		assertEquals("", git(renamed, "status", "--porcelain"), "Everything committed");

		// The name is the project's, so on main, with only the name, and the
		// change leaves main after it, so its release keeps the name
		assertEquals("Rename the application to cake-orders-2", git(renamed, "log", "-1", "--format=%s", "main"));
		assertEquals("app/pom.xml", git(renamed, "show", "--name-only", "--format=", "main"));
		assertTrue(git(renamed, "show", "main:app/pom.xml").contains("<application>cake-orders-2</application>"));
		assertEquals(git(renamed, "rev-parse", "main"), git(renamed, "merge-base", "main", "HEAD"));
		assertEquals("", git(renamed, "diff", "main", "HEAD", "--", "app/pom.xml"), "Nothing of the name to make again");
	}

	private static String git(Path folder, String... arguments) throws Exception {
		java.util.List<String> command = new java.util.ArrayList<>(java.util.List.of("git"));
		command.addAll(java.util.List.of(arguments));
		ProcessBuilder builder = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true);
		builder.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
		builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
		Process process = builder.start();
		String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		process.waitFor();
		return output.trim();
	}

	@Test
	public void projectNameFromTheWords() {
		assertEquals("cake-orders", Projects.projectName("Cake Orders"));
		assertEquals("jo-s-bakery", Projects.projectName("  Jo's Bakery! "), "As the page names it");
		assertEquals("shop", Projects.projectName("123 Shop"));
		assertEquals("", Projects.projectName("!!!"));
	}

}
