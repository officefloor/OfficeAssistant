package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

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
