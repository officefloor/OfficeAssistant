package net.officefloor.assistant;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import tools.jackson.databind.JsonNode;

/**
 * Answers <code>/api/application</code>: the state of the person's
 * application, run for them to try.
 * <p>
 * Every answer is a state or a fixed reason. The page chooses the words.
 *
 * @author Daniel Sagenschneider
 */
public class ApplicationLogic {

	/**
	 * Answers <code>GET /api/application</code>: <code>stopped</code>,
	 * <code>starting</code>, <code>running</code>, or <code>failed</code> with a
	 * fixed reason, such as <code>build_failed</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getApplication(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, Application.get().view());
	}

	/**
	 * Answers <code>GET /api/application/messages</code>: the messages the
	 * application sent people while running on this computer, such as emails,
	 * newest first. <code>sends</code> is <code>false</code> when it is not
	 * running, or can send none.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getMessages(ServerHttpConnection connection) throws IOException {
		JsonNode messages;
		try {
			messages = Application.get().messages();
		} catch (IOException ex) {
			// Stopping, or still starting, so the page asks again
			connection.getResponse().setStatus(HttpStatus.SERVICE_UNAVAILABLE);
			return;
		}
		AiSessionLogic.writeJson(connection, 200,
				Map.of("sends", messages != null, "messages", (messages == null) ? List.of() : messages));
	}

	/**
	 * Answers <code>POST /api/application/display</code>: the person's screen
	 * connected to the display, so the window shows what it is to, placed on
	 * their screen. The display's server calls it as each connects.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 */
	public void displayConnected(ServerHttpConnection connection) {
		Application.get().displayConnected();
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

	/**
	 * Answers <code>POST /api/application/window</code>: the person asked to see
	 * their application, so its window opens, or is brought in front if open.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 */
	public void showWindow(ServerHttpConnection connection) {
		Thread showing = new Thread(() -> Application.get().showWindow(), "Showing the application's window");
		showing.setDaemon(true);
		showing.start();
		connection.getResponse().setStatus(HttpStatus.ACCEPTED);
	}

}
