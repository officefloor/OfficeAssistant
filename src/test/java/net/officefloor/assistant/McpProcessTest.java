package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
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
				ApplicationWindow.DEBUGGING_ADDRESS, "--requests", "/home/assistant/projects/shop/.release/requests.jsonl",
				"/home/assistant/projects/shop"), new McpProcess("officebuild-mcp").command(folder));
	}

	private static int freePort() {
		try (ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
			return socket.getLocalPort();
		} catch (IOException ex) {
			throw new RuntimeException(ex);
		}
	}

}
