package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import net.officefloor.build.mcp.Maven;
import net.officefloor.build.mcp.OfficeBuildTools;
import net.officefloor.build.mcp.PasswordPage;

/**
 * <p>
 * Makes the person's administrator from a sign in as the account's root user,
 * as no role may be taken signed in as root, so OfficeAssistant can do nothing
 * else as root. The user name and password are typed on OfficeAssistant's
 * page, never seen by the AI.
 * <p>
 * Once made, the root session is ended, the web window forgets AWS's sign in,
 * and connecting starts again, so the person signs in as the administrator.
 *
 * @author Daniel Sagenschneider
 */
public class AwsAdministrator {

	/**
	 * Status: made, and connecting again as it.
	 */
	public static final String MADE = "made";

	/**
	 * Status: a user of that name is in the account, so another is chosen.
	 */
	public static final String EXISTS = "exists";

	/**
	 * Status: the account's password policy refused the password.
	 */
	public static final String WEAK_PASSWORD = "weak_password";

	/**
	 * Status: the user name is not one AWS allows.
	 */
	public static final String INVALID_NAME = "invalid_name";

	/**
	 * Status: not connected as root, so there is nothing to make.
	 */
	public static final String NOT_ROOT = "not_root";

	/**
	 * Status: AWS's session ended.
	 */
	public static final String NOT_CONNECTED = "not_connected";

	/**
	 * Status: failed.
	 */
	public static final String FAILED = "failed";

	/**
	 * Statuses OfficeBuild answers that are given to the page as they are.
	 */
	private static final Set<String> ANSWERED = Set.of(MADE, EXISTS, WEAK_PASSWORD, INVALID_NAME, NOT_CONNECTED);

	/**
	 * Makes the user, answering as <code>officebuild:administrator</code> does.
	 */
	@FunctionalInterface
	interface Maker {
		Map<String, Object> make(String username, String password) throws Exception;
	}

	/**
	 * The person's connection to AWS.
	 */
	interface Connection {

		/**
		 * @return State, as {@link AwsConnection.View#state()}.
		 */
		String state();

		/**
		 * Remembers the administrator made, to connect again as.
		 */
		void made(AwsConnection.Made made);

		/**
		 * Ends the root session.
		 */
		void disconnect();

		/**
		 * Starts connecting again.
		 */
		void connect() throws IOException;
	}

	/**
	 * Singleton used by the web server.
	 */
	private static AwsAdministrator singleton = null;

	/**
	 * Obtains the {@link AwsAdministrator}.
	 *
	 * @return {@link AwsAdministrator}.
	 */
	public static synchronized AwsAdministrator get() {
		if (singleton == null) {
			String emulator = System.getenv(GoingLive.EMULATOR_VARIABLE);
			Map<String, String> properties = ((emulator == null) || emulator.isBlank()) ? Map.of()
					: Map.of("officebuild.emulatorPort", emulator.strip());
			String signIn = System.getenv(AwsConnection.SIGN_IN_VARIABLE);
			singleton = new AwsAdministrator(new Connection() {

				@Override
				public String state() {
					return AwsConnection.get().view().state();
				}

				@Override
				public void made(AwsConnection.Made made) {
					AwsConnection.get().administratorMade(made);
				}

				@Override
				public void disconnect() {
					AwsConnection.get().disconnect();
				}

				@Override
				public void connect() throws IOException {
					AwsConnection.get().connect();
				}
			}, (username, password) -> {
				Path folder = Projects.get().activeFolder();
				if (folder == null) {
					return Map.of("status", FAILED, "message", "No project to make the administrator from");
				}
				try (PasswordPage passwords = new PasswordPage()) {
					return new OfficeBuildTools(folder, Maven.installed(), passwords)
							.administrator(username, password, null, properties,
									(message) -> System.out.println("AWS administrator: " + message))
							.getDetails();
				}
			}, () -> WebMcp.get().forgetAwsSignIn((signIn == null) ? "" : signIn));
		}
		return singleton;
	}

	private final Connection connection;

	private final Maker maker;

	private final BooleanSupplier forgetSignIn;

	/**
	 * Instantiate.
	 *
	 * @param connection   {@link Connection}.
	 * @param maker        {@link Maker}.
	 * @param forgetSignIn Forgets AWS's sign in in the web window.
	 */
	AwsAdministrator(Connection connection, Maker maker, BooleanSupplier forgetSignIn) {
		this.connection = connection;
		this.maker = maker;
		this.forgetSignIn = forgetSignIn;
	}

	/**
	 * Makes the administrator, then connects again as it.
	 *
	 * @param username User name.
	 * @param password Password. Never logged.
	 * @return Status.
	 */
	public synchronized String make(String username, String password) {
		if (!"root".equals(this.connection.state())) {
			return NOT_ROOT;
		}
		String name = (username == null) ? "" : username.strip();
		if (name.isEmpty()) {
			return INVALID_NAME;
		}
		if ((password == null) || password.isEmpty()) {
			return WEAK_PASSWORD;
		}
		Map<String, Object> answer;
		try {
			answer = this.maker.make(name, password);
		} catch (Exception ex) {
			// OfficeBuild's message never holds the password
			System.err.println("The AWS administrator could not be made: " + ex.getMessage());
			return FAILED;
		}
		Object status = answer.get("status");
		if (!ANSWERED.contains(status)) {
			System.err.println("The AWS administrator could not be made: " + answer.get("message"));
			return FAILED;
		}
		if (MADE.equals(status)) {
			Object account = answer.get("account");
			this.connection.made(new AwsConnection.Made(name, (account instanceof String text) ? text : null));
			this.connection.disconnect();
			if (!this.forgetSignIn.getAsBoolean()) {
				System.err.println("The web window may still be signed in to AWS as root");
			}
			try {
				this.connection.connect();
			} catch (IOException ex) {
				System.err.println("AWS's sign in could not be opened again: " + ex.getMessage());
			}
		}
		return (String) status;
	}

}
