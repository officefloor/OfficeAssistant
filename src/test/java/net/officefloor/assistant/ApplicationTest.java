package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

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
		public void close() {
			ApplicationTest.this.happened.add("close");
		}
	});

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
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000"), this.happened, "No window");

		// Not running, so only the window is closed
		this.application.stop();
		assertEquals(List.of("run 2026-12-05T10-15-00Z/0000", "close"), this.happened);
	}

	@Test
	public void nothingToTry() {
		this.application.start(null);
		assertEquals(new Application.View("stopped", null), this.application.view());
		assertEquals(List.of(), this.happened);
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
