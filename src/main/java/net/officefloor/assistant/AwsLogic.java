package net.officefloor.assistant;

import java.io.IOException;
import java.util.Map;

import net.officefloor.server.http.HttpStatus;
import net.officefloor.server.http.ServerHttpConnection;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers <code>/api/aws</code>: the person's connection to their AWS account.
 *
 * @author Daniel Sagenschneider
 */
public class AwsLogic {

	private static final JsonMapper mapper = JsonMapper.builder().build();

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
	 * Answers <code>POST /api/aws/administrator</code>: connected as the
	 * account's root user, the person chose their administrator's user name and
	 * password, typed on the page, never seen by the AI. Answers the status, as
	 * {@link AwsAdministrator#make(String, String)}.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to read or write.
	 */
	public void makeAdministrator(ServerHttpConnection connection) throws IOException {
		String username;
		String password;
		try {
			JsonNode body = mapper.readTree(connection.getRequest().getEntity().readAllBytes());
			username = body.path("username").asString("");
			password = body.path("password").asString("");
		} catch (JacksonException ex) {
			username = "";
			password = "";
		}
		String status = AwsAdministrator.get().make(username, password);
		AiSessionLogic.writeJson(connection, 200, Map.of("status", status));
	}

	/**
	 * Answers <code>GET /api/aws/costs</code>: the account's costs, read while
	 * connected the first time each day, as {@link AwsCosts#view()}.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getCosts(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, AwsCosts.json(AwsCosts.get().view()));
	}

	/**
	 * Answers <code>POST /api/aws/costs</code>: the person pressed Costs, so
	 * AWS's Billing page opens in the web window, for an account whose costs are
	 * only there. Answers the status, as {@link AwsCosts#open()}.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void openCosts(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, Map.of("status", AwsCosts.get().open()));
	}

	/**
	 * Answers <code>DELETE /api/aws</code>: the person pressed Disconnect.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 */
	public void disconnectAws(ServerHttpConnection connection) {
		AwsConnection.get().disconnect();
		AwsCosts.get().forget(); // another account's costs are never shown
		connection.getResponse().setStatus(HttpStatus.NO_CONTENT);
	}

}
