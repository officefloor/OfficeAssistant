package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link Application}: run for the person to try after each turn, and
 * stopped with its window closed when they send a prompt.
 *
 * @author Daniel Sagenschneider
 */
public class ApplicationTest {

	private static final Change.Trying TRYING = new Change.Trying("2026-12-05T10-15-00Z",
			"2026-12-05T10-15-00Z/0000", null);

	/**
	 * What happened, in order.
	 */
	private final List<String> happened = new CopyOnWriteArrayList<>();

	/**
	 * Let go to finish the run.
	 */
	private final CountDownLatch letGo = new CountDownLatch(1);

	/**
	 * Outcome of the run.
	 */
	private volatile Application.Started outcome = new Application.Started("running", "https://localhost:8443",
			Path.of("certificate.pem"));

	/**
	 * Whether the application answers, as it stops when built.
	 */
	private volatile boolean isAnswering = true;

	static {
		Application.watchInterval = java.time.Duration.ofMillis(50);
	}

	private final Application application = new Application(new Application.Runner() {

		@Override
		public Application.Started run(Change.Trying trying) {
			ApplicationTest.this.happened.add("run " + trying.prompt());
			try {
				ApplicationTest.this.letGo.await(10, TimeUnit.SECONDS);
			} catch (InterruptedException ex) {
				throw new IllegalStateException(ex);
			}
			return ApplicationTest.this.outcome;
		}

		@Override
		public void stop() {
			ApplicationTest.this.happened.add("stop");
		}

		@Override
		public boolean isAnswering(String address) {
			return ApplicationTest.this.isAnswering;
		}
	}, new Application.Window() {

		@Override
		public void open(String address, Path certificate) {
			ApplicationTest.this.happened.add("open " + address + " " + certificate);
		}

		@Override
		public void notice(Application.Notice notice) {
			ApplicationTest.this.happened.add("notice " + notice.name().toLowerCase());
		}

		@Override
		public void close() {
			ApplicationTest.this.happened.add("close");
		}

		@Override
		public void raise() {
			ApplicationTest.this.happened.add("raise");
		}

		@Override
		public boolean isOpen() {
			return ApplicationTest.this.isOpen;
		}

		@Override
		public boolean isShowing(String address) {
			return ApplicationTest.this.isShowing;
		}
	});

	/**
	 * Whether the window shows the application's page, loaded.
	 */
	private volatile boolean isShowing = true;

	/**
	 * Whether the window is open, as the person may close it.
	 */
	private volatile boolean isOpen = true;

	@Test
	public void runsThenOpensItsWindow() throws Exception {
		this.application.start(TRYING);
		assertEquals(new Application.View("starting", null), this.application.view());
		this.letGo.countDown();
		this.await(() -> this.application.view().state(), "running");
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000", "open https://localhost:8443 certificate.pem"),
				this.happened);

		// A prompt sent closes the window, then stops it
		this.application.stop();
		assertEquals(new Application.View("stopped", null), this.application.view());
		assertEquals(List.of("close", "stop"), this.happened.subList(2, 4));
	}

	@Test
	public void awaitsItStarting() throws Exception {
		this.application.start(TRYING);
		assertFalse(this.application.awaitStarted(java.time.Duration.ofMillis(300)), "Still starting");
		this.letGo.countDown();
		assertTrue(this.application.awaitStarted(java.time.Duration.ofSeconds(10)));

		// Not running answers at once
		this.application.stop();
		assertFalse(this.application.awaitStarted(java.time.Duration.ofMinutes(1)));
	}

	@Test
	public void awaitsItsWindowShowingIt() throws Exception {
		this.isShowing = false;
		this.letGo.countDown();
		this.application.start(TRYING);
		this.await(() -> this.application.view().state(), "running");
		long started = System.nanoTime();
		Thread thread = new Thread(() -> {
			try {
				Thread.sleep(500);
			} catch (InterruptedException ex) {
				return;
			}
			this.isShowing = true;
		});
		thread.start();
		assertTrue(this.application.awaitStarted(java.time.Duration.ofSeconds(10)));
		assertTrue(System.nanoTime() - started >= java.time.Duration.ofMillis(400).toNanos(), "Waited for the window");
	}

	@TempDir
	public Path runFolder;

	@Test
	public void opensItsWindowOnceTheAiRunsIt() throws Exception {
		// Stopped as the AI built it
		this.letGo.countDown();
		this.application.start(TRYING);
		this.await(() -> this.application.view().state(), "running");
		this.isAnswering = false;
		this.await(() -> this.application.view().state(), "stopped");
		this.happened.clear();

		// A run from before is not the one the AI started
		Path runFile = this.runFolder.resolve(Application.RUN_FILE);
		Files.writeString(runFile, "{\"address\":\"https://localhost:8443\"}");
		Files.setLastModifiedTime(runFile, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
		this.isAnswering = true;
		this.application.runByAi(this.runFolder);
		Thread.sleep(300);
		assertEquals(List.of(), this.happened, "Not yet run by the AI");

		// Once it runs, its window opens on it, for the AI and the person
		Files.writeString(runFile, "{\"address\":\"https://localhost:8443\",\"signIns\":[]}");
		this.await(() -> this.application.view().state(), "running");
		assertEquals(List.of("open https://localhost:8443 " + this.runFolder.resolve(Application.CERTIFICATE_FILE)),
				this.happened);

		// Started again once the turn ends, as its version is not known
		this.application.start(TRYING, "abc");
		this.await(() -> this.happened.size(), 3);
		assertEquals("run 2026-12-05T10-15-00Z/0000", this.happened.get(1));
	}

	@Test
	public void readsTheMessagesItSent() throws Exception {
		assertNull(this.application.messages(), "Not running");
		com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer
				.create(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/.local/messages/list.json", (exchange) -> {
			byte[] list = "{\"messages\":[{\"id\":\"1\",\"kind\":\"email\",\"subject\":\"Your receipt\"}]}".getBytes();
			exchange.sendResponseHeaders(200, list.length);
			exchange.getResponseBody().write(list);
			exchange.close();
		});
		server.start();
		try {
			// Its certificate is not asked for over HTTP, though says where run.json is
			this.outcome = new Application.Started("running", "http://localhost:" + server.getAddress().getPort(),
					this.runFolder.resolve(Application.CERTIFICATE_FILE));
			this.letGo.countDown();
			this.application.start(TRYING);
			this.await(() -> this.application.view().state(), "running");

			// Can send none, or names a path that is not a stand in's
			Path runFile = this.runFolder.resolve(Application.RUN_FILE);
			Files.writeString(runFile, "{\"signIns\":[]}");
			assertNull(this.application.messages());
			Files.writeString(runFile, "{\"messages\":\"@elsewhere.example.com/\"}");
			assertNull(this.application.messages());

			// Those it sent
			Files.writeString(runFile, "{\"messages\":\"/.local/messages/list.json\"}");
			assertEquals("Your receipt", this.application.messages().get(0).path("subject").asString());

			// Not answering
			server.stop(0);
			assertThrows(java.io.IOException.class, () -> this.application.messages());
		} finally {
			server.stop(0);
		}
		this.application.stop();
		assertNull(this.application.messages(), "Stopped");
	}

	@Test
	public void opensItsWindowWhenTheAiRunsItBeforeItIsSeenToStop() throws Exception {
		this.letGo.countDown();
		this.application.start(TRYING);
		this.await(() -> this.application.view().state(), "running");
		this.happened.clear();

		// Run by the AI, as built, before seen to stop
		this.application.runByAi(this.runFolder);
		this.isAnswering = false;
		Thread.sleep(300); // long enough to be seen to stop
		Files.writeString(this.runFolder.resolve(Application.RUN_FILE), "{\"address\":\"https://localhost:8443\"}");
		this.isAnswering = true;
		this.await(() -> this.happened.size(), 2);
		assertEquals(List.of("close", "open https://localhost:8443 " + this.runFolder.resolve(Application.CERTIFICATE_FILE)),
				this.happened);
		assertEquals(new Application.View("running", null), this.application.view());
	}

	@Test
	public void leftToOfficeAssistantWhileItStartsIt() throws Exception {
		this.application.start(TRYING);
		Files.writeString(this.runFolder.resolve(Application.RUN_FILE), "{\"address\":\"https://localhost:8443\"}");
		this.application.runByAi(this.runFolder);
		this.letGo.countDown();
		this.await(() -> this.application.view().state(), "running");
		Thread.sleep(300);
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000", "open https://localhost:8443 certificate.pem"),
				this.happened, "Opened once");
	}

	@Test
	public void startedOnceWhileStarting() throws Exception {
		this.application.start(TRYING);
		this.application.start(new Change.Trying(TRYING.change(), TRYING.prompt(), null));
		this.letGo.countDown();
		this.await(() -> this.application.view().state(), "running");
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000", "open https://localhost:8443 certificate.pem"),
				this.happened, "Run once");

		// Once running, a turn's end starts it again, as its version is not known
		this.application.start(TRYING);
		this.await(() -> this.happened.size(), 4);
		assertEquals("run 2026-12-05T10-15-00Z/0000", this.happened.get(2));
	}

	@Test
	public void startedAgainWhenBuiltWhileStarting() throws Exception {
		this.application.start(TRYING);
		this.await(() -> this.happened.size(), 1);

		// The AI builds, stopping the one still starting, so the turn's end starts it again
		this.application.building();
		this.application.start(TRYING);
		this.await(() -> this.happened.size(), 2);
		assertEquals("run 2026-12-05T10-15-00Z/0000", this.happened.get(1), "Run again, rather than taken as starting");
		this.letGo.countDown();
		this.await(() -> this.application.view().state(), "running");
	}

	@Test
	public void leftRunningWhenNothingChanged() throws Exception {
		this.letGo.countDown();
		this.application.start(TRYING, "version 1");
		this.await(() -> this.application.view().state(), "running");

		// Nothing changed or built in the turn, so left running as it was
		this.application.start(new Change.Trying(TRYING.change(), "2026-12-05T10-15-00Z/0001", null), "version 1");
		Thread.sleep(300);
		assertEquals(2, this.happened.size(), "Not run again: " + this.happened);
		assertEquals(new Application.View("running", null), this.application.view());

		// Changed, though not built, so run again with the change
		this.application.start(new Change.Trying(TRYING.change(), "2026-12-05T10-15-00Z/0002", null), "version 2");
		this.await(() -> this.happened.size(), 4);
		assertEquals("run 2026-12-05T10-15-00Z/0002", this.happened.get(2));
	}

	@Test
	public void startedAgainWhenNoLongerAnswering() throws Exception {
		this.letGo.countDown();
		this.application.start(TRYING, "version 1");
		this.await(() -> this.application.view().state(), "running");

		// Stopped with OfficeBuild's MCP server, as it starts again, before seen to stop
		this.isAnswering = false;
		this.application.start(TRYING, "version 1");
		this.await(() -> this.happened.stream().filter((each) -> each.startsWith("run ")).count(), 2L);
		this.isAnswering = true;
		this.await(() -> this.application.view().state(), "running");
	}

	@Test
	public void closedOnceBuilt() throws Exception {
		this.letGo.countDown();
		this.application.start(TRYING);
		this.await(() -> this.application.view().state(), "running");

		// Running while the AI works, until it builds, which stops it
		Thread.sleep(300);
		assertEquals(new Application.View("running", null), this.application.view());
		this.isAnswering = false;
		this.await(() -> this.application.view().state(), "stopped");
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000", "open https://localhost:8443 certificate.pem", "close"),
				this.happened, "Its window closed, as it is being built");

		// The turn's end starts it with what was built
		this.isAnswering = true;
		Change.Trying next = new Change.Trying(TRYING.change(), "2026-12-05T10-15-00Z/0001", null);
		this.application.start(next);
		this.await(() -> this.application.view().state(), "running");
		assertEquals("run 2026-12-05T10-15-00Z/0001", this.happened.get(3));
	}

	@Test
	public void stoppedWhileStarting() throws Exception {
		this.outcome = new Application.Started("stopped", null, null);
		this.application.start(TRYING);
		this.await(() -> this.happened.isEmpty() ? null : this.happened.get(0), "run 2026-12-05T10-15-00Z/0000");
		this.application.stop();
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000", "close", "stop"), this.happened);

		// Even should it say it is running, as it finished before the stop
		this.outcome = new Application.Started("running", "https://localhost:8443", null);
		this.letGo.countDown();
		Thread.sleep(200);
		assertEquals(new Application.View("stopped", null), this.application.view());
		assertEquals(3, this.happened.size(), "No window opened: " + this.happened);
	}

	@Test
	public void failedWithItsReason() throws Exception {
		this.outcome = new Application.Started("build_failed", null, null);
		this.letGo.countDown();
		this.application.start(TRYING);
		this.await(() -> this.application.view().state(), "failed");
		assertEquals(new Application.View("failed", "build_failed"), this.application.view());
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000", "notice failed"), this.happened,
				"The window asks for it to be fixed");

		// Closed as the AI builds it to fix it, so the application's window comes next
		this.application.building();
		this.application.building();
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000", "notice failed", "close"), this.happened);

		// Not running, so only the window is closed
		this.application.stop();
		assertEquals("close", this.happened.get(3));
	}

	@Test
	public void nothingToTry() throws Exception {
		this.application.start(null);
		assertEquals(new Application.View("stopped", null), this.application.view());
		assertEquals(List.of("notice waiting"), this.happened, "The window says it will show the application");
		this.application.start(null);
		assertEquals(1, this.happened.size(), "Shown once");

		// Once there is something to try, the notice closes as it is built
		this.letGo.countDown();
		this.application.start(TRYING);
		this.await(() -> this.application.view().state(), "running");
		assertEquals(List.of("notice waiting", "close", "run 2026-12-05T10-15-00Z/0000",
				"open https://localhost:8443 certificate.pem"), this.happened);
	}

	@Test
	public void showsWhatIsDueOnceTheDisplayConnects() throws Exception {
		// Nothing yet, such as while the first project is set up
		this.application.displayConnected();
		assertEquals(List.of("notice waiting"), this.happened);
		this.application.displayConnected();
		assertEquals(List.of("notice waiting", "notice waiting"), this.happened, "Placed again on the screen");

		// Running, with its window open, so left as it is
		this.letGo.countDown();
		this.application.start(TRYING);
		this.await(() -> this.application.view().state(), "running");
		this.happened.clear();
		this.application.displayConnected();
		assertEquals(List.of(), this.happened);

		// The person closed it, so it opens again
		this.isOpen = false;
		this.application.displayConnected();
		assertEquals(List.of("open https://localhost:8443 certificate.pem"), this.happened);
	}

	@Test
	public void showsTheWindowAsThePersonAsks() throws Exception {
		// Closed, with nothing yet, so the notice opens
		this.isOpen = false;
		this.application.showWindow();
		assertEquals(List.of("notice waiting"), this.happened);

		// Running, with its window closed by the person, so it opens again
		this.letGo.countDown();
		this.application.start(TRYING);
		this.await(() -> this.application.view().state(), "running");
		this.happened.clear();
		this.application.showWindow();
		assertEquals(List.of("open https://localhost:8443 certificate.pem"), this.happened);

		// Open, so brought in front, not opened again
		this.isOpen = true;
		this.happened.clear();
		this.application.showWindow();
		assertEquals(List.of("raise"), this.happened);
	}

	@Test
	public void unavailableWithoutTheMcpServer() throws Exception {
		int port;
		try (ServerSocket socket = new ServerSocket(0)) {
			port = socket.getLocalPort();
		}
		Application.Runner runner = Application.mcpRunner(port);
		assertEquals(new Application.Started(Application.UNAVAILABLE, null, null), runner.run(TRYING));
		runner.stop(); // nothing to stop
	}

	private <T> void await(Supplier<T> value, T expected) throws InterruptedException {
		long end = System.currentTimeMillis() + Duration.ofSeconds(10).toMillis();
		while (!expected.equals(value.get())) {
			assertTrue(System.currentTimeMillis() < end, "Waited for " + expected + ", was " + value.get());
			Thread.sleep(20);
		}
	}

}
