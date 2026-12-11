package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

import net.officefloor.build.deployer.AwsAccess;
import net.officefloor.build.deployer.Deployer;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.regions.Region;

/**
 * <p>
 * The AI's read only look at the person's AWS account, once they are connected:
 * the {@link ConsoleWindow}, signed in with the read only role,
 * <code>officebuild-investigate</code>.
 * <p>
 * The role is made, with the person's full sign in, the first time the AI looks,
 * and kept up to date once each time OfficeAssistant starts. It costs nothing.
 * AWS Emulator has no console, so there it is never available.
 *
 * @author Daniel Sagenschneider
 */
public class AwsReadOnly {

	/**
	 * Region where the role is taken, and the console signs in.
	 */
	static final Region REGION = Region.of(AwsConnection.SIGN_IN_REGION);

	/**
	 * Readies the {@link ConsoleWindow} to sign in with the person's AWS
	 * connection, as OfficeAssistant starts.
	 */
	public static void ready() {
		String emulator = System.getenv(GoingLive.EMULATOR_VARIABLE);
		boolean isEmulator = (emulator != null) && !emulator.isBlank();
		AwsReadOnly readOnly = new AwsReadOnly(() -> !isEmulator && GoingLive.isAwsConnected(),
				() -> AwsConnection.get().credentials());
		ConsoleWindow.get().ready(readOnly::isAvailable, readOnly::signIn);
	}

	/**
	 * Supplies the person's sign in.
	 */
	@FunctionalInterface
	interface Person {
		AwsCredentialsProvider credentials();
	}

	private final BooleanSupplier connected;

	private final Person person;

	/**
	 * ARN of the role, once made in this run of OfficeAssistant.
	 */
	private String role = null;

	/**
	 * Instantiate.
	 *
	 * @param connected Indicates whether connected to AWS.
	 * @param person    The person's sign in.
	 */
	AwsReadOnly(BooleanSupplier connected, Person person) {
		this.connected = connected;
		this.person = person;
	}

	/**
	 * Indicates whether the AI may look at the account.
	 *
	 * @return <code>true</code> while connected to AWS.
	 */
	boolean isAvailable() {
		return this.connected.getAsBoolean();
	}

	/**
	 * Obtains the address signing in to the console, read only, making the role
	 * the first time.
	 *
	 * @param page Page of the console to open.
	 * @return Address signing in. Never logged.
	 * @throws IOException If fails to sign in.
	 */
	String signIn(String page) throws IOException {
		if (!this.isAvailable()) {
			throw new IOException("Not connected to AWS");
		}
		AwsCredentialsProvider credentials = this.person.credentials();
		String role = this.role(credentials);
		return AwsConsole.signIn(credentials, role, REGION, page, AwsConsole.FEDERATION, null);
	}

	/**
	 * Obtains the role, making it or bringing it up to date the first time.
	 */
	private synchronized String role(AwsCredentialsProvider credentials) throws IOException {
		if (this.role == null) {
			Path folder = Files.createTempDirectory("officeassistant-readonly-");
			try {
				this.role = new Deployer(new Deployer.Configuration(folder, "officeassistant", REGION,
						AwsAccess.aws(credentials)).progress((message) -> System.out.println("AWS read only: " + message)))
						.ensureInvestigateRole();
			} catch (Exception ex) {
				throw new IOException("The read only role could not be made: " + ex.getMessage(), ex);
			} finally {
				Files.deleteIfExists(folder);
			}
		}
		return this.role;
	}

}
