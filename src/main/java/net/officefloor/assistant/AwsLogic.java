package net.officefloor.assistant;

import java.io.IOException;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;

/**
 * Answers <code>/api/aws</code>: the person's connection to their AWS account.
 *
 * @author Daniel Sagenschneider
 */
public class AwsLogic {

	/**
	 * Answers <code>GET /api/aws</code>.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getAws(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, AwsConnection.get().view());
	}

	/**
	 * Answers <code>POST /api/aws</code>: the person pressed Connect to AWS, so
	 * AWS's sign in opens in the AWS window.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If can not listen for the web window coming back.
	 */
	public void connectAws(ServerHttpConnection connection) throws IOException {
		AwsConnection.get().connect();
		connection.getResponse().setStatus(HttpStatus.ACCEPTED);
	}

	/**
	 * Answers <code>DELETE /api/aws</code>: the person pressed Disconnect.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 */
	public void disconnectAws(ServerHttpConnection connection) {
		AwsConnection.get().disconnect();
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

}
