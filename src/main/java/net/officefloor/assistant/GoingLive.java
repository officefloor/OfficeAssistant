package net.officefloor.assistant;

import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import net.officefloor.build.mcp.Maven;
import net.officefloor.build.mcp.OfficeBuildTools;
import net.officefloor.build.mcp.PasswordPage;

/**
 * Takes the application live with OfficeBuild, run by OfficeAssistant itself,
 * never through the AI: deploying with the person's AWS session, as
 * {@link AwsConnection} keeps it, and pushing <code>main</code> to its
 * CodeCommit repository.
 *
 * @author Daniel Sagenschneider
 */
public class GoingLive implements Release.Live {

	/**
	 * Indicates whether connected to AWS.
	 */
	private final BooleanSupplier connected;

	/**
	 * Environment variable giving the port of AWS Emulator, inside
	 * OfficeAssistant's container, that stands in for AWS. Only ever given by
	 * the end to end tests, so going live is tried with no AWS account.
	 */
	public static final String EMULATOR_VARIABLE = "OFFICEASSISTANT_AWS_EMULATOR_PORT";

	/**
	 * Build properties given OfficeBuild.
	 */
	private final Map<String, String> properties;

	/**
	 * Checks the AWS account.
	 */
	private final Supplier<String> account;

	/**
	 * What deploying asked, unanswered, when the application has sign in and no
	 * administrator, as OfficeCloud's sign in names it.
	 */
	static final String ADMINISTRATOR_PASSWORD = "administrator.password";

	/**
	 * Instantiate.
	 *
	 * @param connected Indicates whether connected to AWS.
	 */
	public GoingLive(BooleanSupplier connected) {
		this(connected, null);
	}

	/**
	 * Instantiate.
	 *
	 * @param connected    Indicates whether connected to AWS.
	 * @param emulatorPort Port of AWS Emulator standing in for AWS, or
	 *                     <code>null</code> for AWS.
	 */
	public GoingLive(BooleanSupplier connected, String emulatorPort) {
		this(connected, emulatorPort, () -> null);
	}

	/**
	 * Instantiate.
	 *
	 * @param connected    Indicates whether connected to AWS.
	 * @param emulatorPort Port of AWS Emulator standing in for AWS, or
	 *                     <code>null</code> for AWS.
	 * @param account      Checks the AWS account, as
	 *                     {@link Release.Live#checkAccount()}.
	 */
	public GoingLive(BooleanSupplier connected, String emulatorPort, Supplier<String> account) {
		this.connected = connected;
		this.properties = ((emulatorPort == null) || emulatorPort.isBlank()) ? Map.of()
				: Map.of("officebuild.emulatorPort", emulatorPort.strip());
		this.account = account;
	}

	/**
	 * Instantiate, connected as {@link AwsConnection} says.
	 */
	public GoingLive() {
		this(GoingLive::isAwsConnected, System.getenv(EMULATOR_VARIABLE), GoingLive::checkAwsAccount);
	}

	/**
	 * Checks the AWS account the person connected. AWS Emulator has no account
	 * plan, so is left out unless a stand in for AWS's account is given.
	 *
	 * @return As {@link AwsAccount#check(software.amazon.awssdk.auth.credentials.AwsCredentialsProvider, URI)}.
	 */
	static String checkAwsAccount() {
		String endpoint = System.getenv(AwsAccount.ENDPOINT_VARIABLE);
		boolean isStandIn = (endpoint != null) && !endpoint.isBlank();
		String emulator = System.getenv(EMULATOR_VARIABLE);
		if (!isStandIn && (emulator != null) && !emulator.isBlank()) {
			return null;
		}
		try {
			return AwsAccount.check(AwsConnection.get().credentials(), isStandIn ? URI.create(endpoint.strip()) : null);
		} catch (RuntimeException ex) {
			System.err.println("The AWS account could not be checked: " + ex.getMessage());
			return null; // not known, so the deploy decides
		}
	}

	@Override
	public String checkAccount() {
		return this.account.get();
	}

	/**
	 * Indicates whether connected to AWS. Not knowing is not connected, so the
	 * release waits for the person to connect again, rather than failing.
	 *
	 * @return <code>true</code> if connected.
	 */
	static boolean isAwsConnected() {
		try {
			return "connected".equals(AwsConnection.get().view().state());
		} catch (RuntimeException ex) {
			System.err.println("Whether connected to AWS is not known: " + ex.getMessage());
			return false;
		}
	}

	@Override
	public boolean isConnected() {
		return this.connected.getAsBoolean();
	}

	@Override
	public void connect() {
		try {
			if (!"connecting".equals(AwsConnection.get().view().state())) {
				AwsConnection.get().connect();
			}
		} catch (java.io.IOException | RuntimeException ex) {
			System.err.println("AWS's sign in could not be opened: " + ex.getMessage());
		}
	}

	@Override
	public Answer deploy(Path folder) {
		return this.deploy(folder, new Deploying() {

			@Override
			public void step(String step) {
				// Not told
			}

			@Override
			public void parts(int done, int of) {
				// Not told
			}
		});
	}

	/**
	 * Obtains the step of deploying from what OfficeBuild says it is doing.
	 *
	 * @param message What OfficeBuild says.
	 * @return Step, as a fixed <code>deploy_</code> status, or
	 *         <code>null</code> if not a new step.
	 */
	static String deployStep(String message) {
		if ((message == null) || message.isBlank()) {
			return null;
		}
		if (message.startsWith("Waiting for ")) {
			return "deploy_waiting";
		} else if (message.startsWith("Removing ") && message.endsWith(", which failed to be created")) {
			return "deploy_clearing";
		} else if (message.startsWith("Uploading ")) {
			return "deploy_uploading";
		} else if (message.startsWith("Giving the application its address")) {
			return "deploy_address";
		} else if (message.startsWith("Making secret ") || message.startsWith("Writing provided secret ")) {
			return "deploy_secrets";
		} else if (message.startsWith("Packaged code ") || message.startsWith("Described ")
				|| message.startsWith("Wrote ") || message.startsWith("Component ")) {
			return "deploy_preparing";
		} else if (message.startsWith("Creating ") || message.startsWith("Updating ")) {
			// Each stack is named by the application, then what it holds
			String stack = message.strip();
			return stack.endsWith("-code") ? "deploy_code"
					: stack.endsWith("-edgefirst") ? "deploy_protection"
							: stack.endsWith("-edgelast") ? "deploy_plan" : "deploy_application";
		}
		return null;
	}

	/**
	 * How OfficeBuild tells how many of a stack's parts are made.
	 */
	private static final java.util.regex.Pattern PARTS = java.util.regex.Pattern
			.compile("Made (\\d+) of (\\d+) parts of .+");

	/**
	 * Obtains how many parts are made, from what OfficeBuild says.
	 *
	 * @param message What OfficeBuild says.
	 * @return {@link Release.Parts}, or <code>null</code> if it does not tell the
	 *         parts.
	 */
	static Release.Parts deployParts(String message) {
		java.util.regex.Matcher matcher = (message == null) ? null : PARTS.matcher(message.strip());
		if ((matcher == null) || !matcher.matches()) {
			return null;
		}
		try {
			return new Release.Parts(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
		} catch (NumberFormatException ex) {
			return null;
		}
	}

	@Override
	public Answer deploy(Path folder, Deploying deploying) {
		if (!this.isConnected()) {
			return new Answer(Release.NOT_CONNECTED, null);
		}
		try (PasswordPage passwords = new PasswordPage()) {
			OfficeBuildTools.Outcome outcome = new OfficeBuildTools(folder, Maven.installed(), passwords).deploy(null,
					null, this.properties, null, (message) -> {
						progress(message);
						String step = deployStep(message);
						if (step != null) {
							deploying.step(step);
						}
						Release.Parts parts = deployParts(message);
						if (parts != null) {
							deploying.parts(parts.done(), parts.of());
						}
					});
			if (!outcome.isSuccess()) {
				System.err.println("The application could not be deployed: " + outcome.getMessage());
				return new Answer(this.isConnected() ? Release.DEPLOY_FAILED : Release.NOT_CONNECTED, null);
			}
			Object address = outcome.getDetails().get("address");
			Object unanswered = outcome.getDetails().get("unanswered");
			boolean isAdministratorNeeded = (unanswered instanceof java.util.List<?> names)
					&& names.contains(ADMINISTRATOR_PASSWORD);
			return new Answer(Release.DEPLOYED, (address == null) ? null : String.valueOf(address),
					isAdministratorNeeded);
		} catch (Exception ex) {
			System.err.println("The application could not be deployed: " + ex.getMessage());
			return new Answer(Release.DEPLOY_FAILED, null);
		}
	}

	@Override
	public Answer push(Path folder) {
		if (!this.isConnected()) {
			return new Answer(Release.NOT_CONNECTED, null);
		}
		try (PasswordPage passwords = new PasswordPage()) {
			OfficeBuildTools.Outcome outcome = new OfficeBuildTools(folder, Maven.installed(), passwords).push(null,
					this.properties, GoingLive::progress);
			Object status = outcome.getDetails().get("status");
			if (outcome.isSuccess()) {
				return new Answer(Release.PUSHED, null);
			}
			System.err.println("The code could not be kept: " + outcome.getMessage());
			return new Answer(Release.NOT_CONNECTED.equals(status) ? Release.NOT_CONNECTED : Release.PUSH_FAILED,
					null);
		} catch (Exception ex) {
			System.err.println("The code could not be kept: " + ex.getMessage());
			return new Answer(Release.PUSH_FAILED, null);
		}
	}

	@Override
	public String addAdministrator(Path folder, String username, String password) {
		if (!this.isConnected()) {
			return Release.NOT_CONNECTED;
		}
		try (PasswordPage passwords = new PasswordPage()) {
			OfficeBuildTools.Outcome outcome = new OfficeBuildTools(folder, Maven.installed(), passwords)
					.addUser(username, password, true, null, this.properties, GoingLive::progress);
			Object status = outcome.getDetails().get("status");
			if (outcome.isSuccess()) {
				return Release.ADDED;
			} else if (Release.WEAK_PASSWORD.equals(status) || Release.NO_USERNAME.equals(status)) {
				return (String) status;
			}
			System.err.println("The first administrator could not be added: " + outcome.getMessage());
			return this.isConnected() ? Release.FAILED : Release.NOT_CONNECTED;
		} catch (Exception ex) {
			System.err.println("The first administrator could not be added: " + ex.getMessage());
			return Release.FAILED;
		}
	}

	/**
	 * Writes what OfficeBuild is doing, for whoever looks after OfficeAssistant.
	 */
	private static void progress(String message) {
		System.out.println("Going live: " + message);
	}

}
