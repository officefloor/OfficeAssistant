package net.officefloor.assistant;

import java.io.IOException;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers <code>/api/display</code>: how the person's screen shows things.
 *
 * @author Daniel Sagenschneider
 */
public class DisplayLogic {

	/**
	 * {@link JsonMapper}.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Answers <code>POST /api/display</code>: the page says the scale it shows
	 * at, <code>{"scale":2}</code>, so each window opened next is scaled the
	 * same.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to read the request.
	 */
	public void setScale(ServerHttpConnection connection) throws IOException {
		double scale;
		try {
			JsonNode body = mapper.readTree(connection.getRequest().getEntity().readAllBytes());
			scale = body.path("scale").asDouble(0);
		} catch (JacksonException ex) {
			scale = 0;
		}
		if (DisplayWindow.roundScale(scale) <= 0) {
			connection.getResponse().setStatus(HttpStatus.BAD_REQUEST);
			return;
		}
		DisplayWindow.setPageScale(scale);
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

}
