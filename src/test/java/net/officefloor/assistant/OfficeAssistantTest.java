package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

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
	public void welcomePage() throws Exception {
		assumeTrue(OfficeAssistantTest.class.getResource("/PUBLIC/index.html") != null,
				"Front end not built, as built with -Dweb.skip");
		MockHttpResponse response = this.server.send(MockHttpServer.mockRequest("/"));
		assertEquals(200, response.getStatus().getStatusCode(), "Should serve the front end");
		String html = response.getEntity(null);
		assertTrue(html.contains("<title>OfficeAssistant</title>"), "Should be the front end: " + html);
		assertTrue(html.contains("id=\"root\""), "Should have where the front end draws: " + html);
	}

}
