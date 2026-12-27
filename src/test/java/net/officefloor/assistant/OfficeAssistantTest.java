package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.build.mcp.Seeding;

import net.officefloor.server.http.HttpMethod;
import net.officefloor.server.http.mock.MockHttpResponse;
import net.officefloor.server.http.mock.MockHttpServer;
import net.officefloor.woof.mock.MockWoofServerExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests OfficeAssistant's web server: its front end and its API.
 *
 * @author Daniel Sagenschneider
 */
public class OfficeAssistantTest {

	private static final ObjectMapper mapper = new ObjectMapper();

	@RegisterExtension
	public final MockWoofServerExtension server = new MockWoofServerExtension();

	@TempDir
	Path work;

	@TempDir
	Path home;

	/**
	 * Folders the MCP server was started in.
	 */
	private final List<Path> mcp = new CopyOnWriteArrayList<>();

	@BeforeEach
	public void useProjects() throws Exception {
		ProjectsTest.project(this.work, "cake-orders");
		Projects.use(new Projects(this.work, this.home, (work, name) -> {
			try {
				ProjectsTest.project(work, name);
				return Seeding.Status.SEEDED;
			} catch (Exception ex) {
				return Seeding.Status.FAILED;
			}
		}, this.mcp::add));
	}

	/**
	 * Fixed reason the application fails with, once started.
	 */
	private static final String BUILD_FAILED = "build_failed";

	@AfterEach
	public void noProjects() {
		Projects.use(null);
		Application.use(null);
		Release.use(null);
	}

	@Test
	public void application() throws Exception {
		Application application = new Application(new Application.Runner() {

			@Override
			public Application.Started run(Change.Trying trying) {
				return new Application.Started(BUILD_FAILED, null, null);
			}

			@Override
			public void stop() {
			}
		}, new Application.Window() {

			@Override
			public void open(String address, java.nio.file.Path certificate) {
			}

			@Override
			public void notice(Application.Notice notice) {
			}

			@Override
			public void close() {
			}
		});
		Application.use(application);
		JsonNode stopped = this.application(200);
		assertEquals("stopped", stopped.get("state").asString());
		assertTrue(stopped.get("reason").isNull(), "No reason: " + stopped);

		// Failed, with its fixed reason for the page to choose the words
		application.start(new Change.Trying("2026-12-05T10-15-00Z", "2026-12-05T10-15-00Z/0000", null));
		long end = System.currentTimeMillis() + 10_000;
		while (!"failed".equals(this.application(200).get("state").asString())) {
			assertTrue(System.currentTimeMillis() < end, "Should fail");
			Thread.sleep(20);
		}
		assertEquals(BUILD_FAILED, this.application(200).get("reason").asString());
	}

	private JsonNode application(int status) throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/application"));
		String entity = response.getEntity(null);
		assertEquals(status, response.getStatus().getStatusCode(), "Should answer: " + entity);
		return mapper.readTree(entity);
	}

	@Test
	public void status() throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/status"));
		String entity = response.getEntity(null);
		assertEquals(200, response.getStatus().getStatusCode(), "Should answer: " + entity);
		JsonNode status = mapper.readTree(entity);
		assertNotEquals(StatusLogic.UNKNOWN, status.get("version").asString(), "Version should be written in");
		assertEquals(StatusLogic.getVersion(), status.get("version").asString());
		assertEquals(System.getProperty("java.version"), status.get("java").asString());
		assertEquals(System.getProperty("user.home"), status.get("home").get("path").asString());
		assertEquals(StatusLogic.getWorkFolder().toString(), status.get("work").get("path").asString());
	}

	@Test
	public void refusesAScaleThatIsNot() throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/display")
				.method(HttpMethod.POST).header("content-type", "application/json").entity("{\"scale\":\"big\"}"));
		assertEquals(400, response.getStatus().getStatusCode());
	}

	@Test
	public void aiStatusWhenTheAiIsNotRunning() throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/ai/status"));
		String entity = response.getEntity(null);
		assertEquals(200, response.getStatus().getStatusCode(), "Should answer: " + entity);
		JsonNode ai = mapper.readTree(entity);
		assertFalse(ai.get("available").asBoolean(), "AI is not running: " + entity);
		assertTrue(ai.get("message").asString() != null, "Should say the AI is not answering: " + entity);
	}

	@Test
	public void signInWhenTheAiIsNotRunning() throws Exception {
		MockHttpResponse response = this.server.send(
				MockHttpServer.mockRequest("/api/ai/signin").method(HttpMethod.POST));
		assertEquals(503, response.getStatus().getStatusCode(), "Should say the AI is not answering");
	}

	@Test
	public void setModelWhenTheAiIsNotRunning() throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/ai/model")
				.method(HttpMethod.POST).header("content-type", "application/json")
				.entity("{\"model\":\"claude-sonnet-5-5\"}"));
		assertEquals(503, response.getStatus().getStatusCode(), "Should say the AI is not answering");
	}

	@Test
	public void createAiSessionWhenTheAiIsNotRunning() throws Exception {
		MockHttpResponse response = this.server.send(
				MockHttpServer.mockRequest("/api/ai/sessions").method(HttpMethod.POST));
		assertEquals(503, response.getStatus().getStatusCode(), "Should say the AI is not answering");
	}

	@Test
	public void eventsForAnUnknownAiSession() throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest(
				"/api/ai/events?session=00000000000000000000000000000000&after=0"));
		assertEquals(404, response.getStatus().getStatusCode(), "Should say there is no such session");
	}

	@Test
	public void messageForAnUnknownAiSession() throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/ai/messages")
				.method(HttpMethod.POST).header("content-type", "application/json")
				.entity("{\"session\":\"00000000000000000000000000000000\",\"text\":\"hello\"}"));
		assertEquals(404, response.getStatus().getStatusCode(), "Should say there is no such session");
	}

	@Test
	public void examplesGivenInParts() throws Exception {
		Path project = this.work.resolve("cake-orders");
		String[] prototyping = { "2026-12-18T01-00-00Z" };
		boolean[] released = { false };
		ExampleFiles.use(new ExampleFiles(new ExampleFiles.Project() {

			@Override
			public Path folder() {
				return project;
			}

			@Override
			public String prototyping() {
				return prototyping[0];
			}

			@Override
			public boolean isReleased() {
				return released[0];
			}
		}, new Person("sam", "Sam Baker"), java.time.Clock.systemUTC()));
		try {
			MockHttpResponse first = this.server.send(MockHttpServer.mockRequest("/api/examples?name=prices.csv&last=false")
					.method(HttpMethod.POST).header("content-type", "application/octet-stream").entity("name,"));
			String entity = first.getEntity(null);
			assertEquals(200, first.getStatus().getStatusCode(), entity);
			String id = mapper.readTree(entity).get("id").asString();
			MockHttpResponse last = this.server.send(MockHttpServer.mockRequest("/api/examples?upload=" + id + "&last=true")
					.method(HttpMethod.POST).header("content-type", "application/octet-stream").entity("price\n"));
			entity = last.getEntity(null);
			assertEquals(200, last.getStatus().getStatusCode(), entity);
			JsonNode saved = mapper.readTree(entity);
			assertEquals("saved", saved.get("status").asString());
			assertEquals("text/csv", saved.get("file").get("kind").asString());
			assertEquals(11, saved.get("file").get("size").asInt());
			assertEquals("name,price\n", Files.readString(project.resolve(".examples/prices.csv")));

			// Listed, and asked of the AI by its name
			JsonNode listed = mapper.readTree(this.server.send(MockHttpServer.mockRequest("/api/examples")).getEntity(null));
			assertEquals("prices.csv", listed.get("files").get(0).get("name").asString());
			assertEquals(ExampleFiles.prompt(List.of("prices.csv")),
					AiSessionLogic.examplesPrompt(mapper.readTree("[\"prices.csv\", \"prices.csv\"]")));
			assertEquals(null, AiSessionLogic.examplesPrompt(mapper.readTree("[\"menu.pdf\"]")),
					"Only a file given");

			// A part of a file not being given
			MockHttpResponse unknown = this.server.send(MockHttpServer.mockRequest("/api/examples?upload=" + id + "&last=true")
					.method(HttpMethod.POST).header("content-type", "application/octet-stream").entity("more"));
			assertEquals(404, unknown.getStatus().getStatusCode());

			// Removed
			assertEquals(204, this.server.send(MockHttpServer.mockRequest("/api/examples?name=prices.csv")
					.method(HttpMethod.DELETE)).getStatus().getStatusCode());
			assertEquals(404, this.server.send(MockHttpServer.mockRequest("/api/examples?name=prices.csv")
					.method(HttpMethod.DELETE)).getStatus().getStatusCode());

			// Only while prototyping
			prototyping[0] = null;
			MockHttpResponse refused = this.server.send(MockHttpServer.mockRequest("/api/examples?name=prices.csv&last=true")
					.method(HttpMethod.POST).header("content-type", "application/octet-stream").entity("name"));
			entity = refused.getEntity(null);
			assertEquals(409, refused.getStatus().getStatusCode(), entity);
			assertEquals("not_prototyping", mapper.readTree(entity).get("status").asString());
			assertEquals(null, AiSessionLogic.examplesPrompt(mapper.readTree("[\"prices.csv\"]")));

			// Or once live, for the next change
			released[0] = true;
			assertEquals(200, this.server.send(MockHttpServer.mockRequest("/api/examples?name=prices.csv&last=true")
					.method(HttpMethod.POST).header("content-type", "application/octet-stream").entity("name"))
					.getStatus().getStatusCode());
		} finally {
			ExampleFiles.use(null);
		}
	}

	@Test
	public void voiceWhenWhisperIsNotInstalled() throws Exception {
		assumeFalse(Files.isExecutable(VoiceLogic.getWhisper()), "Whisper is installed");
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/voice?last=true")
				.method(HttpMethod.POST).header("content-type", "application/octet-stream").entity("sound"));
		String entity = response.getEntity(null);
		assertEquals(503, response.getStatus().getStatusCode(), "Should say voice is not ready: " + entity);
		assertTrue(mapper.readTree(entity).get("message").asString().contains("Type"),
				"Should say to type instead: " + entity);
	}

	@Test
	public void textForAnUnknownRecording() throws Exception {
		MockHttpResponse response = this.server.send(
				MockHttpServer.mockRequest("/api/voice?recording=00000000000000000000000000000000"));
		assertEquals(404, response.getStatus().getStatusCode(), "Should say there is no such recording");
	}

	@Test
	public void projects() throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/projects"));
		String entity = response.getEntity(null);
		assertEquals(200, response.getStatus().getStatusCode(), "Should answer: " + entity);
		JsonNode projects = mapper.readTree(entity);
		assertEquals("ready", projects.get("state").asString());
		assertEquals("cake-orders", projects.get("active").asString());
		assertEquals("cake-orders", projects.get("projects").get(0).asString());
		assertTrue(projects.get("named").asBoolean());
		assertEquals(List.of(this.work.resolve("cake-orders")), this.mcp);
	}

	@Test
	public void startProject() throws Exception {
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/projects")
				.method(HttpMethod.POST).header("content-type", "application/json").entity("{\"name\":\"flower-shop\"}"));
		assertEquals(202, response.getStatus().getStatusCode(), "Should start seeding");
		long giveUp = System.currentTimeMillis() + 5000;
		while (!"flower-shop".equals(Projects.get().getActive()) && (System.currentTimeMillis() < giveUp)) {
			Thread.sleep(10);
		}
		assertEquals("flower-shop", Projects.get().getActive());
	}

	@Test
	public void startProjectRefused() throws Exception {
		MockHttpResponse invalid = this.server.send(MockHttpServer.mockRequest("/api/projects")
				.method(HttpMethod.POST).header("content-type", "application/json").entity("{\"name\":\"Flower Shop\"}"));
		assertEquals(400, invalid.getStatus().getStatusCode());
		assertEquals("name_not_valid", mapper.readTree(invalid.getEntity(null)).get("reason").asString());
		MockHttpResponse exists = this.server.send(MockHttpServer.mockRequest("/api/projects")
				.method(HttpMethod.POST).header("content-type", "application/json").entity("{\"name\":\"cake-orders\"}"));
		assertEquals(409, exists.getStatus().getStatusCode());
		assertEquals("already_exists", mapper.readTree(exists.getEntity(null)).get("reason").asString());
	}

	/**
	 * A {@link Release} that can be made to be running, with nothing to run.
	 */
	private static class StandInRelease extends Release {

		private volatile boolean running = false;

		private StandInRelease() {
			super(Person.of("jsmith", "Jo Smith", "assistant"), () -> "claude", (project, instruction) -> null,
					new Release.Checker() {

						@Override
						public Release.Checked check(boolean isQuality, String since) {
							return Release.Checked.of(Release.CHECKED);
						}

						@Override
						public String checkBefore(String before) {
							return Release.CHECK_FAILED;
						}
					}, () -> {
					}, (run) -> {
					});
		}

		@Override
		public synchronized boolean isRunning() {
			return this.running;
		}
	}

	@Test
	public void release() throws Exception {
		StandInRelease release = new StandInRelease();
		Release.use(release);

		// Nothing known, as the project is not a change being prototyped
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/release"));
		String entity = response.getEntity(null);
		assertEquals(200, response.getStatus().getStatusCode(), "Should answer: " + entity);
		JsonNode view = mapper.readTree(entity);
		assertEquals("none", view.get("outcome").asString());
		assertTrue(view.get("stage").isNull(), "No stage: " + view);
		MockHttpResponse refused = this.server.send(MockHttpServer.mockRequest("/api/release").method(HttpMethod.POST));
		entity = refused.getEntity(null);
		assertEquals(409, refused.getStatus().getStatusCode(), "Should refuse: " + entity);
		assertEquals("not_prototyping", mapper.readTree(entity).get("reason").asString());
		MockHttpResponse notCancelled = this.server
				.send(MockHttpServer.mockRequest("/api/release").method(HttpMethod.DELETE));
		entity = notCancelled.getEntity(null);
		assertEquals(409, notCancelled.getStatus().getStatusCode(), "Should refuse: " + entity);
		assertEquals("not_releasing", mapper.readTree(entity).get("reason").asString());

		// No other project while releasing, as OfficeBuild's MCP server stays in it
		release.running = true;
		ProjectsTest.project(this.work, "flower-shop");
		MockHttpResponse other = this.server.send(MockHttpServer.mockRequest("/api/projects/active")
				.method(HttpMethod.POST).header("content-type", "application/json").entity("{\"name\":\"flower-shop\"}"));
		entity = other.getEntity(null);
		assertEquals(409, other.getStatus().getStatusCode(), "Should refuse: " + entity);
		assertEquals("releasing", mapper.readTree(entity).get("reason").asString());
		MockHttpResponse started = this.server.send(MockHttpServer.mockRequest("/api/projects")
				.method(HttpMethod.POST).header("content-type", "application/json").entity("{\"name\":\"bakery\"}"));
		assertEquals(409, started.getStatus().getStatusCode());
		assertEquals("cake-orders", Projects.get().getActive());
	}

	@Test
	public void activateProject() throws Exception {
		ProjectsTest.project(this.work, "flower-shop");
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/api/projects/active")
				.method(HttpMethod.POST).header("content-type", "application/json").entity("{\"name\":\"flower-shop\"}"));
		assertEquals(204, response.getStatus().getStatusCode());
		assertEquals("flower-shop", Projects.get().getActive());
		MockHttpResponse missing = this.server.send(MockHttpServer.mockRequest("/api/projects/active")
				.method(HttpMethod.POST).header("content-type", "application/json").entity("{\"name\":\"missing\"}"));
		assertEquals(404, missing.getStatus().getStatusCode());
	}

	@Test
	public void noSessionWhileTheProjectIsSeeded() throws Exception {
		Projects.use(new Projects(this.work.resolve("empty"), this.home, (work, name) -> {
			try {
				Thread.sleep(10_000);
			} catch (InterruptedException ex) {
				// Ended
			}
			return Seeding.Status.FAILED;
		}, this.mcp::add));
		this.server.send(MockHttpServer.mockRequest("/api/projects"));
		MockHttpResponse response = this.server.send(
				MockHttpServer.mockRequest("/api/ai/sessions").method(HttpMethod.POST));
		assertEquals(409, response.getStatus().getStatusCode(), "Should say the application is being set up");
	}

	@Test
	public void welcomePage() throws Exception {
		assumeTrue(OfficeAssistantTest.class.getResource("/PUBLIC/index.html") != null,
				"Front end not built, as built with -Dweb.skip");
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/"));
		assertEquals(200, response.getStatus().getStatusCode(), "Should serve the front end");
		String html = response.getEntity(null);
		assertTrue(html.contains("<title>Office Assistant</title>"), "Should be the front end: " + html);
		assertTrue(html.contains("id=\"root\""), "Should have where the front end draws: " + html);
	}

}
