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
		AiSessionLogic.writeJson(connection, 200, AwsConnection.get().viewKnown());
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
		AiSessionLogic.writeJson(connection, 200, AwsCosts.get().view());
	}

	/**
	 * Answers <code>POST /api/aws/costs</code>: the person asked for AWS's
	 * Billing page, so it opens in the web window. Answers the status, as {@link AwsCosts#open()}.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void openCosts(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, Map.of("status", AwsCosts.get().open()));
	}

	/**
	 * Answers <code>POST /api/aws/costs/budget</code>,
	 * <code>{"amount":"10","email":"..."}</code>: the person set their running
	 * budget. The email may be left out once there is one. Answers the status, as
	 * {@link AwsCosts#setBudget(String, String)}.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void setBudget(ServerHttpConnection connection) throws IOException {
		String amount;
		String email;
		try {
			JsonNode given = mapper.readTree(connection.getRequest().getEntity().readAllBytes());
			amount = given.path("amount").asString("");
			email = given.path("email").asString(null);
		} catch (JacksonException ex) {
			amount = "";
			email = null;
		}
		AiSessionLogic.writeJson(connection, 200, Map.of("status", AwsCosts.get().setBudget(amount, email)));
	}

	/**
	 * Answers <code>POST /api/aws/costs/advice</code>: the person pressed Ask
	 * the AI about this, on their costs. What it says is given with the costs.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void adviseCosts(ServerHttpConnection connection) throws IOException {
		AwsCosts.get().advise(Projects.get().getActive());
		AiSessionLogic.writeJson(connection, 202, Map.of("status", "advising"));
	}

	/**
	 * Answers <code>GET /api/aws/removal</code>: removing the application from
	 * AWS, as {@link AwsRemoval#view()}.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void getRemoval(ServerHttpConnection connection) throws IOException {
		AiSessionLogic.writeJson(connection, 200, AwsRemoval.get().view());
	}

	/**
	 * Answers <code>POST /api/aws/removal</code>: the person pressed Remove from
	 * AWS, so what would be removed is listed. Nothing is removed.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void listRemoval(ServerHttpConnection connection) throws IOException {
		removal(connection, AwsRemoval.get().list(Projects.get().activeFolder(), Projects.get().getActive()));
	}

	/**
	 * Answers <code>POST /api/aws/removal/confirm</code>: the person typed the
	 * application's name and pressed to remove it for good, from AWS and from
	 * this computer.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to read or write.
	 */
	public void confirmRemoval(ServerHttpConnection connection) throws IOException {
		String name;
		try {
			JsonNode body = mapper.readTree(connection.getRequest().getEntity().readAllBytes());
			name = body.path("name").asString("");
		} catch (JacksonException ex) {
			name = "";
		}
		removal(connection, AwsRemoval.get().remove(name));
	}

	/**
	 * Answers <code>POST /api/aws/removal/help</code>: some of it could not be
	 * removed, and the person asked for help.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void helpRemoval(ServerHttpConnection connection) throws IOException {
		removal(connection, AwsRemoval.get().askForHelp());
	}

	/**
	 * Answers <code>DELETE /api/aws/removal</code>: the person closed it.
	 *
	 * @param connection {@link ServerHttpConnection}.
	 * @throws IOException If fails to write the answer.
	 */
	public void closeRemoval(ServerHttpConnection connection) throws IOException {
		removal(connection, AwsRemoval.get().close());
	}

	private static void removal(ServerHttpConnection connection, String status) throws IOException {
		if (AwsRemoval.STARTED.equals(status)) {
			connection.getResponse().setStatus(HttpStatus.ACCEPTED);
		} else {
			AiSessionLogic.writeJson(connection, 409, Map.of("reason", status));
		}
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
