package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.officefloor.frame.api.manage.OfficeFloor;
import net.officefloor.woof.WoOF;

/**
 * Tests a file the person gives is kept byte for byte, through the real web
 * server rather than its mock, which only takes text.
 *
 * @author Daniel Sagenschneider
 */
public class ExamplesOverHttpTest {

	@TempDir
	public Path project;

	@Test
	public void keepsEveryByte() throws Exception {
		ExampleFiles.use(new ExampleFiles(new ExampleFiles.Project() {

			@Override
			public Path folder() {
				return ExamplesOverHttpTest.this.project;
			}

			@Override
			public String prototyping() {
				return "2026-12-19T01-00-00Z";
			}
		}, new Person("sam", "Sam Baker"), java.time.Clock.systemUTC()));
		int httpPort = freePort();
		try (OfficeFloor officeFloor = WoOF.open(httpPort, freePort())) {

			// Every byte value, as a byte of 255 was once taken as the end
			byte[] content = new byte[512];
			for (int i = 0; i < content.length; i++) {
				content[i] = (byte) i;
			}
			HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest
					.newBuilder(URI.create("http://127.0.0.1:" + httpPort + "/api/examples?name=every.bin&last=true"))
					.header("content-type", "application/octet-stream")
					.POST(HttpRequest.BodyPublishers.ofByteArray(content)).build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(200, response.statusCode(), response.body());
			assertArrayEquals(content, Files.readAllBytes(this.project.resolve(".examples/every.bin")));
		} finally {
			ExampleFiles.use(null);
		}
	}

	private static int freePort() throws Exception {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

}
