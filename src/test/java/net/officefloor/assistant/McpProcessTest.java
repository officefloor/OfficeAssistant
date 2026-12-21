package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/**
 * Tests {@link McpProcess} waits for the MCP server to answer, so the project
 * is ready only once the AI can build in it.
 *
 * @author Daniel Sagenschneider
 */
public class McpProcessTest {

	@Test
	public void waitsUntilTheServerListens() throws Exception {
		int port = freePort();
		CompletableFuture<ServerSocket> listening = CompletableFuture.supplyAsync(() -> {
			try {
				Thread.sleep(500);
				return new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
			} catch (IOException | InterruptedException ex) {
				throw new RuntimeException(ex);
			}
		});
		try {
			assertTrue(McpProcess.awaitListening(port, Duration.ofSeconds(10), () -> true));
		} finally {
			listening.get(10, TimeUnit.SECONDS).close();
		}
	}

	@Test
	public void stopsWaitingOnceTheServerStops() {
		long start = System.nanoTime();
		assertFalse(McpProcess.awaitListening(freePort(), Duration.ofSeconds(10), () -> false));
		assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 5, "Should not wait");
	}

	@Test
	public void stopsWaitingAfterTheTimeout() {
		assertFalse(McpProcess.awaitListening(freePort(), Duration.ofMillis(300), () -> true));
	}

	@Test
	public void recordsTheRequestsForTheSecurityStage() {
		java.nio.file.Path folder = java.nio.file.Path.of("/home/assistant/projects/shop");
		assertEquals(java.util.List.of("officebuild-mcp", "--http", String.valueOf(McpProcess.PORT), "--window",
				ApplicationWindow.DEBUGGING_ADDRESS, "--requests", "/home/assistant/projects/shop/.release/requests.jsonl", "--tests", TestsLogic.FOLDER.toString(),
				"--costs", AwsCosts.file(Path.of(System.getProperty("user.home"))).toString(),
				"--without-aws", "--history", "/home/assistant/projects/shop/.release/history.json",
				"/home/assistant/projects/shop"), new McpProcess("officebuild-mcp").command(folder, true));
	}

	@Test
	public void servesPrototypingWithoutTests() {
		java.nio.file.Path folder = java.nio.file.Path.of("/home/assistant/projects/shop");
		assertEquals(java.util.List.of("officebuild-mcp", "--http", String.valueOf(McpProcess.PORT), "--window",
				ApplicationWindow.DEBUGGING_ADDRESS, "--requests", "/home/assistant/projects/shop/.release/requests.jsonl", "--tests", TestsLogic.FOLDER.toString(),
				"--costs", AwsCosts.file(Path.of(System.getProperty("user.home"))).toString(),
				"--without-aws", "--prototyping", "/home/assistant/projects/shop"),
				new McpProcess("officebuild-mcp").command(folder, false));
	}

	@Test
	public void startsAgainOnlyWhenWhatItServesChanges(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp)
			throws Exception {
		// A stand in for the MCP server, that keeps running
		java.nio.file.Path server = temp.resolve("mcp");
		java.nio.file.Files.writeString(server, "#!/bin/sh\nexec sleep 60\n");
		server.toFile().setExecutable(true);
		java.nio.file.Path shop = java.nio.file.Files.createDirectories(temp.resolve("shop"));
		java.nio.file.Path cafe = java.nio.file.Files.createDirectories(temp.resolve("cafe"));
		McpProcess process = new McpProcess(server.toString());
		process.startTimeout = Duration.ofMillis(50);
		try {
			// Not being released, as Git shows, so prototyping
			process.workIn(shop);
			assertEquals(1, process.started.size());
			assertTrue(process.started.get(0).contains("--prototyping"));

			// Already prototyping
			process.serve(shop, false);
			assertEquals(1, process.started.size());

			// Releasing, then prototyping again
			process.serve(shop, true);
			assertEquals(2, process.started.size());
			assertFalse(process.started.get(1).contains("--prototyping"));
			process.serve(shop, true);
			assertEquals(2, process.started.size());
			process.serve(shop, false);
			assertEquals(3, process.started.size());
			assertTrue(process.started.get(2).contains("--prototyping"));

			// Another project
			process.serve(cafe, false);
			assertEquals(4, process.started.size());
			assertTrue(process.started.get(3).contains(cafe.toAbsolutePath().toString()));
		} finally {
			process.stop();
		}
	}

	@Test
	public void stopsWhatTheServerLeftRunning(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp)
			throws Exception {
		// A stand in for the MCP server that, once stopped, leaves the application it ran
		java.nio.file.Path child = temp.resolve("child");
		java.nio.file.Path server = temp.resolve("mcp");
		java.nio.file.Files.writeString(server,
				"#!/bin/sh\nsleep 60 &\necho $! > '" + child + "'\nexec sleep 60\n");
		server.toFile().setExecutable(true);
		java.nio.file.Path shop = java.nio.file.Files.createDirectories(temp.resolve("shop"));
		McpProcess process = new McpProcess(server.toString());
		process.startTimeout = Duration.ofMillis(50);
		process.workIn(shop);
		long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
		while ((!java.nio.file.Files.exists(child) || java.nio.file.Files.readString(child).isBlank())
				&& (System.nanoTime() < until)) {
			Thread.sleep(20);
		}
		ProcessHandle application = ProcessHandle.of(Long.parseLong(java.nio.file.Files.readString(child).strip()))
				.orElseThrow();
		assertTrue(application.isAlive());

		process.stop();
		assertFalse(application.isAlive(), "Stopped with the server, so its port is free for the next run");
	}

	private static int freePort() {
		try (ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
			return socket.getLocalPort();
		} catch (IOException ex) {
			throw new RuntimeException(ex);
		}
	}

}
