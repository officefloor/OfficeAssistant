package net.officefloor.assistant;

import java.io.IOException;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers <code>/api/web</code>: the web window, where the AI looks around the
 * internet and the person sees it go, or the person browses and the AI sees.
 *
 * @author Daniel Sagenschneider
 */
public class WebLogic {

	/**
	 * What the page is told of the web window.
	 *
	 * @param open     Whether it is open.
	 * @param takeOver Whether the person has it, having pressed Browse the web,
	 *                 until they close it or say they have finished.
	 */
	public record View(boolean open, boolean takeOver) {
	}

	/**
	 * Answers <code>GET /api/web</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getWeb(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, new View(WebWindow.get().isOpen(), WebMcp.get().isTakeOver()));
	}

	/**
	 * Answers <code>POST /api/web</code>: the person asked for the web window,
	 * so it opens, or is brought in front if open.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 */
	public void openWeb(ServerHttpConnection connection) {
		// The person has it, so the AI only sees it
		WebMcp.get().personHas();
		Thread opening = new Thread(() -> {
			WebWindow window = WebWindow.get();
			if (window.isOpen()) {
				window.raise();
			} else {
				window.open();
			}
		}, "Opening the web window");
		opening.setDaemon(true);
		opening.start();
		connection.getResponse().setStatus(HttpStatus.ACCEPTED);
	}

}
