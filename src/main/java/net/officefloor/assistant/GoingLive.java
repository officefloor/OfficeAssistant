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
 * never through the AI. The person's full AWS session, as
 * {@link AwsConnection} keeps it, sets up the operations stack, and finds
 * whether the first administrator is needed. All else is in the narrow sign
 * in: pushing <code>main</code> to its CodeCommit repository, which starts the
 * release pipeline deploying it, and following the pipeline's run.
 *
 * @author Daniel Sagenschneider
 */
public class GoingLive implements Release.Live {

	/**
	 * Indicates whether connected to AWS.
	 */
	private final BooleanSupplier connected;

	/**
	 * Indicates whether known to be connected to AWS, without waiting for it.
	 */
	private BooleanSupplier knownConnected;

	/**
	 * Environment variable giving the port of AWS Emulator, inside
	 * OfficeAssistant's container, that stands in for AWS. Only ever given by
	 * the end to end tests, so going live is tried with no AWS account.
	 */
	public static final String EMULATOR_VARIABLE = "OFFICEASSISTANT_AWS_EMULATOR_PORT";

	/**
	 * Environment variable giving the address of a stand in for CodePipeline,
	 * as AWS Emulator can not run the pipeline's builds. Only ever given by the
	 * end to end tests, with {@link #EMULATOR_VARIABLE}.
	 */
	public static final String PIPELINE_VARIABLE = "OFFICEASSISTANT_PIPELINE_ENDPOINT";

	/**
	 * Environment variable giving the address a stand in serves the live
	 * application at, as AWS Emulator has no hosting. Only ever given by the end
	 * to end tests, with {@link #EMULATOR_VARIABLE}.
	 */
	public static final String LIVE_VARIABLE = "OFFICEASSISTANT_LIVE_ADDRESS";

	/**
	 * Environment variable giving a stand in DNS server, such as
	 * <code>dns://officeassistant-pipeline:5353</code>, answering the name servers
	 * of a domain brought, as it is not real. Used only with AWS Emulator.
	 */
	public static final String DNS_VARIABLE = "OFFICEASSISTANT_DNS_SERVER";

	/**
	 * Readies the narrow sign in with the narrow role, as
	 * {@link AwsConnection#narrow(String)}.
	 */
	public interface Narrow {

		/**
		 * Readies the narrow sign in.
		 *
		 * @param role ARN of the narrow role.
		 * @throws java.io.IOException If fails.
		 */
		void narrow(String role) throws java.io.IOException;
	}

	/**
	 * Build properties given OfficeBuild.
	 */
	private final Map<String, String> properties;

	/**
	 * Checks the AWS account.
	 */
	private final Supplier<String> account;

	/**
	 * Readies the narrow sign in.
	 */
	private final Narrow narrow;

	/**
	 * Build properties given OfficeBuild for the pipeline, such as its stand in.
	 */
	private final Map<String, String> pipelineProperties;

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
		this(connected, emulatorPort, () -> null, (role) -> {
		}, null);
	}

	/**
	 * Instantiate.
	 *
	 * @param connected    Indicates whether connected to AWS.
	 * @param emulatorPort Port of AWS Emulator standing in for AWS, or
	 *                     <code>null</code> for AWS.
	 * @param account      Checks the AWS account, as
	 *                     {@link Release.Live#checkAccount()}.
	 * @param narrow       Readies the narrow sign in.
	 * @param pipeline     Address of a stand in for CodePipeline, or
	 *                     <code>null</code> for AWS's.
	 */
	public GoingLive(BooleanSupplier connected, String emulatorPort, Supplier<String> account, Narrow narrow,
			String pipeline) {
		this(connected, emulatorPort, account, narrow, pipeline, null);
	}

	/**
	 * Instantiate.
	 *
	 * @param connected    Indicates whether connected to AWS.
	 * @param emulatorPort Port of AWS Emulator standing in for AWS, or
	 *                     <code>null</code> for AWS.
	 * @param account      Checks the AWS account, as
	 *                     {@link Release.Live#checkAccount()}.
	 * @param narrow       Readies the narrow sign in.
	 * @param pipeline     Address of a stand in for CodePipeline, or
	 *                     <code>null</code> for AWS's.
	 * @param live         Address a stand in serves the live application at,
	 *                     with AWS Emulator, or <code>null</code>.
	 */
	public GoingLive(BooleanSupplier connected, String emulatorPort, Supplier<String> account, Narrow narrow,
			String pipeline, String live) {
		this.connected = connected;
		this.knownConnected = connected;
		Map<String, String> properties = new java.util.HashMap<>();
		if ((emulatorPort != null) && !emulatorPort.isBlank()) {
			properties.put("officebuild.emulatorPort", emulatorPort.strip());
			if ((live != null) && !live.isBlank()) {
				properties.put("officebuild.emulatorAddress", live.strip());
			}
		}
		this.properties = Map.copyOf(properties);
		this.account = account;
		this.narrow = narrow;
		Map<String, String> pipelineProperties = new java.util.HashMap<>(this.properties);
		if ((pipeline != null) && !pipeline.isBlank()) {
			pipelineProperties.put("officebuild.pipelineEndpoint", pipeline.strip());
		}
		this.pipelineProperties = Map.copyOf(pipelineProperties);
	}

	/**
	 * Instantiate, connected as {@link AwsConnection} says.
	 */
	public GoingLive() {
		this(GoingLive::isAwsConnected, System.getenv(EMULATOR_VARIABLE), GoingLive::checkAwsAccount,
				(role) -> AwsConnection.get().narrow(role), System.getenv(PIPELINE_VARIABLE),
				System.getenv(LIVE_VARIABLE));
		this.knownConnected = () -> AwsConnection.get().isKnownConnected();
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

	@Override
	public boolean isBudgetNeeded() {
		return AwsCosts.get().isBudgetNeeded();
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
	public boolean isKnownConnected() {
		return this.knownConnected.getAsBoolean();
	}

	@Override
	public void connect() {
		try {
			// Connected as root, the person first makes their administrator
			String state = AwsConnection.get().view().state();
			if (!"connecting".equals(state) && !"root".equals(state)) {
				AwsConnection.get().connect();
			}
		} catch (java.io.IOException | RuntimeException ex) {
			System.err.println("AWS's sign in could not be opened: " + ex.getMessage());
		}
	}

	/**
	 * Runs one of OfficeBuild's goals for going live.
	 */
	private interface Goal {
		OfficeBuildTools.Outcome run(OfficeBuildTools tools) throws Exception;
	}

	/**
	 * Runs a goal, answering its outcome, or <code>null</code> if it could not
	 * be run, as when there is no project.
	 */
	private static OfficeBuildTools.Outcome run(Path folder, String doing, Goal goal) {
		try (PasswordPage passwords = new PasswordPage()) {
			return goal.run(new OfficeBuildTools(folder, Maven.installed(), passwords));
		} catch (Exception ex) {
			System.err.println(doing + " failed: " + ex.getMessage());
			return null;
		}
	}

	/**
	 * Obtains the fixed status of an outcome.
	 */
	private static String status(OfficeBuildTools.Outcome outcome) {
		Object status = (outcome == null) ? null : outcome.getDetails().get("status");
		return (status == null) ? null : String.valueOf(status);
	}

	/**
	 * Obtains the message of an outcome, for whoever looks after OfficeAssistant.
	 */
	private static String message(OfficeBuildTools.Outcome outcome) {
		return (outcome == null) ? null : outcome.getMessage();
	}

	/**
	 * Determines whether a failed outcome is from not being connected.
	 */
	private boolean isNotConnected(OfficeBuildTools.Outcome outcome) {
		return !this.isConnected() || Release.NOT_CONNECTED.equals(status(outcome));
	}

	@Override
	public Operations operations(Path folder) {
		if (!this.isConnected()) {
			return new Operations(Release.NOT_CONNECTED);
		}
		OfficeBuildTools.Outcome outcome = run(folder, "Reading the operations stack",
				(tools) -> tools.operations(null, this.properties, GoingLive::progress));
		if ((outcome == null) || !outcome.isSuccess()) {
			if (this.isNotConnected(outcome)) {
				return new Operations(Release.NOT_CONNECTED);
			}
			String failure = message(outcome);
			System.err.println("The operations stack could not be read: " + failure);
			return new Operations(Release.FAILED, null, failure);
		}
		if (!this.readyNarrow(outcome)) {
			return new Operations(Release.FAILED);
		}
		String status = String.valueOf(status(outcome));
		return new Operations(switch (status) {
		case Release.OPERATIONS_NONE, Release.OPERATIONS_CURRENT, Release.OPERATIONS_OLDER -> status;
		case "newer" -> Release.OPERATIONS_NEWER;
		default -> Release.FAILED;
		}, pipeline(outcome.getDetails()));
	}

	/**
	 * Reads where the code is kept and the release pipeline, from the
	 * operations stack's answer.
	 *
	 * @param details Details of the answer.
	 * @return {@link Release.Live.Pipeline}, or <code>null</code> if not made.
	 */
	static Release.Live.Pipeline pipeline(Map<String, Object> details) {
		Object version = details.get("version");
		Object application = details.get("application");
		Object region = details.get("region");
		if (!(version instanceof Number number) || (number.intValue() < 1) || (application == null)
				|| (region == null)) {
			return null;
		}
		return new Release.Live.Pipeline(String.valueOf(region), String.valueOf(application), number.intValue());
	}

	/**
	 * Readies the narrow sign in from the operations stack's answer, once it
	 * names the narrow role.
	 *
	 * @return <code>false</code> if it could not be readied.
	 */
	private boolean readyNarrow(OfficeBuildTools.Outcome outcome) {
		Object role = outcome.getDetails().get("narrow_role");
		if (role == null) {
			return true; // not made yet
		}
		try {
			this.narrow.narrow(String.valueOf(role));
			return true;
		} catch (java.io.IOException ex) {
			System.err.println("The narrow sign in could not be readied: " + ex.getMessage());
			return false;
		}
	}

	@Override
	public SetUp setUp(Path folder, Release.Made made) {
		if (!this.isConnected()) {
			return new SetUp(Release.NOT_CONNECTED, null);
		}
		Map<String, String> properties = new java.util.HashMap<>(this.properties);
		properties.put("officebuild.setUp", "true");
		OfficeBuildTools.Outcome outcome = run(folder, "Setting up the release pipeline",
				(tools) -> tools.operations(null, properties, (message) -> {
					progress(message);
					Release.Parts parts = parts(message);
					if (parts != null) {
						made.parts(parts.done(), parts.of());
					}
				}));
		if ((outcome != null) && outcome.isSuccess()) {
			return this.readyNarrow(outcome) ? new SetUp(Release.SET_UP, null, pipeline(outcome.getDetails()))
					: new SetUp(Release.SET_UP_FAILED, "The release pipeline was set up, but Office Assistant could not"
							+ " write the AWS profile " + AwsConnection.NARROW_PROFILE + " taking its narrow role");
		} else if ("newer".equals(status(outcome))) {
			return new SetUp(Release.OPERATIONS_NEWER, null);
		} else if (this.isNotConnected(outcome)) {
			return new SetUp(Release.NOT_CONNECTED, null);
		}
		String failure = message(outcome);
		System.err.println("The release pipeline could not be set up: " + failure);
		return new SetUp(Release.SET_UP_FAILED, failure);
	}

	@Override
	public String investigate(Path folder) {
		if (!this.isConnected() || !this.properties.isEmpty()) {
			// AWS Emulator has no console
			return Release.NOT_INVESTIGATING;
		}
		try {
			net.officefloor.build.mcp.Project project = net.officefloor.build.mcp.Project.find(folder);
			String page = AwsConsole.stackPage(project.getRegion(), project.getApplication() + "-operations");

			// The AI's own, read only, opens there when it looks
			ConsoleWindow console = ConsoleWindow.get();
			console.openOn(page);

			// The person's, as their administrator, where they make the changes
			WebWindow.get().openPage(page);
			return console.isReady() ? Release.INVESTIGATING : Release.NOT_INVESTIGATING;
		} catch (Exception ex) {
			System.err.println("The release pipeline's stack could not be shown: " + ex.getMessage());
			return Release.NOT_INVESTIGATING;
		}
	}

	/**
	 * Billing, where the account's root user moves it from the Free plan.
	 */
	static final String BILLING_PAGE = "https://console.aws.amazon.com/billing/home";

	/**
	 * CloudFront's distributions, where one on the free price plan is removed.
	 */
	static final String CLOUDFRONT_PAGE = "https://console.aws.amazon.com/cloudfront/v4/home#/distributions";

	@Override
	public void showAccount(String account) {
		if (!this.properties.isEmpty()) {
			// AWS Emulator has no console
			return;
		}
		if (Release.FREE_ACCOUNT_PLAN.equals(account)) {
			AwsWindow.get().openPage(BILLING_PAGE);
		} else if (Release.NO_FREE_PLAN_LEFT.equals(account)) {
			WebWindow.get().openPage(CLOUDFRONT_PAGE);
		}
	}

	@Override
	public String lookInto(Path folder) {
		if (!this.isConnected() || !this.properties.isEmpty()) {
			// AWS Emulator has no console
			return Release.NOT_INVESTIGATING;
		}
		try {
			net.officefloor.build.mcp.Project project = net.officefloor.build.mcp.Project.find(folder);
			ConsoleWindow console = ConsoleWindow.get();
			console.openOn(AwsConsole.pipelinePage(project.getRegion(), project.getApplication()));
			return console.isReady() ? Release.INVESTIGATING : Release.NOT_INVESTIGATING;
		} catch (Exception ex) {
			System.err.println("The release pipeline could not be shown: " + ex.getMessage());
			return Release.NOT_INVESTIGATING;
		}
	}

	@Override
	public void endInvestigation() {
		ConsoleWindow.get().openOn(null);
	}

	@Override
	public void handBack() {
		WebMcp.get().handBack();
	}

	@Override
	public Answer push(Path folder, String branch) {
		return this.push(folder, branch, false);
	}

	@Override
	public Answer replace(Path folder, String branch) {
		return this.push(folder, branch, true, null);
	}

	@Override
	public Answer lease(Path folder, String branch, String expected) {
		return this.push(folder, branch, false, (expected == null) ? LEASE_NONE : expected);
	}

	/**
	 * OfficeBuild's <code>officebuild.lease</code> for a branch that must not be
	 * kept.
	 */
	private static final String LEASE_NONE = "none";

	/**
	 * Pushes a branch, replacing what is kept of it when forced, or only while
	 * kept as the lease says.
	 */
	private Answer push(Path folder, String branch, boolean isForced) {
		return this.push(folder, branch, isForced, null);
	}

	/**
	 * Pushes a branch, replacing what is kept of it when forced, or only while
	 * kept as the lease says.
	 */
	private Answer push(Path folder, String branch, boolean isForced, String lease) {
		if (!this.isConnected()) {
			return new Answer(Release.NOT_CONNECTED, null);
		}
		Map<String, String> properties = new java.util.HashMap<>(this.properties);
		properties.put("officebuild.branch", branch);
		if (isForced) {
			properties.put("officebuild.force", "true");
		}
		if (lease != null) {
			properties.put("officebuild.lease", lease);
		}
		OfficeBuildTools.Outcome outcome = run(folder, "Keeping the code",
				(tools) -> tools.push(AwsConnection.NARROW_PROFILE, properties, GoingLive::progress));
		if ((outcome != null) && outcome.isSuccess()) {
			return new Answer(Release.PUSHED, null);
		}
		String status = status(outcome);
		if ("rejected".equals(status)) {
			return new Answer(Release.PUSH_REJECTED, null);
		} else if ("gone".equals(status)) {
			return new Answer(Release.CODE_GONE, null);
		}
		System.err.println("The code's " + branch + " could not be kept: " + message(outcome));
		return new Answer(this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.PUSH_FAILED, null);
	}

	@Override
	public String deleteBranch(Path folder, String branch, String expected) {
		if (!this.isConnected()) {
			return Release.NOT_CONNECTED;
		}
		Map<String, String> properties = new java.util.HashMap<>(this.properties);
		properties.put("officebuild.branch", branch);
		properties.put("officebuild.delete", "true");
		properties.put("officebuild.lease", expected);
		OfficeBuildTools.Outcome outcome = run(folder, "Removing the release branch",
				(tools) -> tools.push(AwsConnection.NARROW_PROFILE, properties, GoingLive::progress));
		if ((outcome != null) && outcome.isSuccess()) {
			return Release.DELETED;
		} else if ("rejected".equals(status(outcome))) {
			return Release.PUSH_REJECTED;
		}
		System.err.println("The code's " + branch + " could not be removed: " + message(outcome));
		return this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.FAILED;
	}

	@Override
	public Run run(Path folder, String commit, boolean start) {
		if (!this.isConnected()) {
			return new Run(Release.NOT_CONNECTED, null);
		}
		Map<String, String> properties = new java.util.HashMap<>(this.pipelineProperties);
		properties.put("officebuild.commit", commit);
		if (start) {
			properties.put("officebuild.startRun", "true");
		}
		OfficeBuildTools.Outcome outcome = run(folder, "Following the release pipeline",
				(tools) -> tools.operations(AwsConnection.NARROW_PROFILE, properties, (message) -> {
					// Each read of the run is not told
				}));
		if ((outcome == null) || !outcome.isSuccess()) {
			if (this.isNotConnected(outcome)) {
				return new Run(Release.NOT_CONNECTED, null);
			}
			System.err.println("The release pipeline's run could not be read: " + message(outcome));
			return new Run(Release.FAILED, null);
		}
		String run = String.valueOf(outcome.getDetails().get("run"));
		Object action = outcome.getDetails().get("action");
		return new Run(switch (run) {
		case Release.RUN_NONE, Release.RUN_RUNNING, Release.RUN_SUCCEEDED, Release.IMAGE_NOT_FOUND,
				Release.DEPLOY_FAILED ->
			run;
		default -> Release.FAILED;
		}, (action == null) ? null : String.valueOf(action), partsMade(outcome.getDetails()));
	}

	/**
	 * Obtains how many of the application's parts AWS has made, from
	 * OfficeBuild's answer.
	 *
	 * @param details Details of the answer.
	 * @return {@link Release.Parts}, or <code>null</code> when not told.
	 */
	static Release.Parts partsMade(Map<String, ?> details) {
		return ((details.get("parts_made") instanceof Number made) && (details.get("parts_of") instanceof Number of))
				? new Release.Parts(made.intValue(), of.intValue())
				: null;
	}

	@Override
	public Answer deployed(Path folder, boolean isAsked) {
		if (!this.isConnected()) {
			return new Answer(Release.NOT_CONNECTED, null);
		}
		Map<String, String> properties = new java.util.HashMap<>(this.properties);
		properties.put("officebuild.asks", String.valueOf(isAsked));
		// Reading the users needs the full sign in
		OfficeBuildTools.Outcome outcome = run(folder, "Reading what is deployed",
				(tools) -> tools.deployed(isAsked ? null : AwsConnection.NARROW_PROFILE, properties,
						GoingLive::progress));
		if ((outcome == null) || !outcome.isSuccess() || !Release.DEPLOYED.equals(status(outcome))) {
			System.err.println("What is deployed could not be read: " + message(outcome));
			return new Answer(this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.FAILED, null);
		}
		Object address = outcome.getDetails().get("address");
		// Any way of signing in, by password or through a provider, and no administrator yet
		boolean isAdministratorNeeded = Boolean.TRUE.equals(outcome.getDetails().get("administratorNeeded"));
		return new Answer(Release.DEPLOYED, (address == null) ? null : String.valueOf(address),
				isAdministratorNeeded);
	}

	@Override
	public String fetch(Path folder) {
		return this.fetch(folder, Git.MAIN);
	}

	@Override
	public String fetch(Path folder, String branch) {
		if (!this.isConnected()) {
			return Release.NOT_CONNECTED;
		}
		Map<String, String> properties = new java.util.HashMap<>(this.properties);
		properties.put("officebuild.branch", branch);
		OfficeBuildTools.Outcome outcome = run(folder, "Fetching the code",
				(tools) -> tools.fetch(AwsConnection.NARROW_PROFILE, properties, GoingLive::progress));
		String status = status(outcome);
		if ((outcome != null) && outcome.isSuccess()) {
			return Release.FETCHED.equals(status) ? Release.FETCHED : Release.NOT_FOUND;
		} else if (Release.NOT_SET_UP.equals(status) || "gone".equals(status)) {
			// No repository, as nothing went live yet, until a gone one is asked about
			return Release.NOT_SET_UP;
		} else if (this.isNotConnected(outcome)) {
			return Release.NOT_CONNECTED;
		}
		System.err.println("The code could not be fetched: " + message(outcome));
		return Release.FAILED;
	}

	@Override
	public History history(Path folder) {
		if (!this.isConnected()) {
			return new History(Release.NOT_CONNECTED, null);
		}
		// Connecting to the database needs the full sign in, though only reading
		OfficeBuildTools.Outcome outcome = run(folder, "Reading the migrations applied",
				(tools) -> tools.history(null, this.properties, GoingLive::progress));
		String status = status(outcome);
		if ((outcome != null) && outcome.isSuccess() && Release.READ.equals(status)) {
			Object applied = outcome.getDetails().get("applied");
			java.util.List<java.util.Map<String, Object>> migrations = new java.util.ArrayList<>();
			if (applied instanceof java.util.List<?> list) {
				for (Object each : list) {
					if (each instanceof java.util.Map<?, ?> migration) {
						java.util.Map<String, Object> copy = new java.util.LinkedHashMap<>();
						migration.forEach((key, value) -> copy.put(String.valueOf(key), value));
						migrations.add(copy);
					}
				}
			}
			return new History(Release.READ, migrations);
		} else if ((outcome != null) && outcome.isSuccess()) {
			return new History(Release.NOT_DEPLOYED, java.util.List.of());
		}
		System.err.println("The migrations applied could not be read: " + message(outcome));
		return new History(this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.FAILED, null);
	}

	@Override
	public Secrets secrets(Path folder) {
		if (!this.isConnected()) {
			return new Secrets(Release.NOT_CONNECTED, java.util.List.of());
		}
		OfficeBuildTools.Outcome outcome = run(folder, "Reading the secrets in AWS",
				(tools) -> tools.secrets(null, this.properties, GoingLive::progress));
		if ((outcome == null) || !outcome.isSuccess()) {
			System.err.println("The secrets in AWS could not be read: " + message(outcome));
			return new Secrets(this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.FAILED,
					java.util.List.of());
		}
		java.util.List<Need> missing = new java.util.ArrayList<>();
		if (outcome.getDetails().get("needs") instanceof java.util.List<?> needs) {
			for (Object each : needs) {
				if ((each instanceof java.util.Map<?, ?> need) && "missing".equals(need.get("state"))) {
					missing.add(new Need(String.valueOf(need.get("component")), String.valueOf(need.get("id")),
							String.valueOf(need.get("kind")), String.valueOf(need.get("description"))));
				}
			}
		}
		return new Secrets(Release.READ, missing);
	}

	@Override
	public java.util.List<String> servicesGiven(Path folder, String address) {
		// A service outside AWS is one whose secret the person gives
		OfficeBuildTools.Outcome secrets = run(folder, "Reading the services outside AWS",
				(tools) -> tools.secrets(null, this.properties, GoingLive::progress));
		java.util.Set<String> components = new java.util.TreeSet<>();
		if ((secrets != null) && (secrets.getDetails().get("needs") instanceof java.util.List<?> needs)) {
			for (Object each : needs) {
				if ((each instanceof java.util.Map<?, ?> need) && (need.get("component") != null)) {
					components.add(String.valueOf(need.get("component")));
				}
			}
		} else {
			System.err.println("The services outside AWS could not be read: " + message(secrets));
		}
		java.util.List<String> given = new java.util.ArrayList<>();
		for (String component : components) {
			OfficeBuildTools.Outcome outcome = run(folder, "Reading the values of " + component,
					(tools) -> tools.componentValues(component));
			if ((outcome != null) && (outcome.getDetails().get("values") instanceof java.util.List<?> values)
					&& values.stream().anyMatch((each) -> (each instanceof java.util.Map<?, ?> value)
							&& address.equals(value.get("value")))) {
				given.add(component);
			}
		}
		return given;
	}

	@Override
	public Saved provideSecret(Path folder, String component, String need, String secret, Path file) {
		if (!this.isConnected()) {
			return new Saved(Release.NOT_CONNECTED, null);
		}
		OfficeBuildTools.Outcome outcome = run(folder, "Saving the secret in AWS",
				(tools) -> tools.provideSecret(component, need, secret, file, null, this.properties,
						GoingLive::progress));
		String status = status(outcome);
		if ((outcome != null) && outcome.isSuccess()) {
			return new Saved(Release.SAVED, null);
		} else if (Release.NOT_VALID.equals(status)) {
			return new Saved(Release.NOT_VALID, message(outcome));
		}
		System.err.println("The secret could not be saved: " + status);
		return new Saved(this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.FAILED, null);
	}

	/**
	 * Route 53's registration of a domain, where the person buys one.
	 */
	static final String REGISTER_DOMAIN_PAGE = "https://us-east-1.console.aws.amazon.com/route53/domains/home#/DomainSearch";

	@Override
	public Domain domain(Path folder, String domain, boolean bring) {
		if (!this.isConnected()) {
			return new Domain(Release.NOT_CONNECTED, null, null, java.util.List.of());
		}
		Map<String, String> properties = new java.util.HashMap<>(this.properties);
		String dns = System.getenv(DNS_VARIABLE);
		if (!this.properties.isEmpty() && (dns != null) && !dns.isBlank()) {
			// Only a stand in for AWS has a stand in for DNS
			properties.put("officebuild.dnsServer", dns.strip());
		}
		OfficeBuildTools.Outcome outcome = run(folder, (domain == null) ? "Reading the domain" : "Choosing the domain",
				(tools) -> tools.domain(domain, bring, null, properties, GoingLive::progress));
		String status = status(outcome);
		if (outcome == null) {
			return new Domain(Release.FAILED, null, null, java.util.List.of());
		}
		java.util.Map<String, Object> details = outcome.getDetails();
		java.util.List<String> servers = new java.util.ArrayList<>();
		if (details.get("nameServers") instanceof java.util.List<?> listed) {
			listed.forEach((server) -> servers.add(String.valueOf(server)));
		}
		String named = (details.get("domain") instanceof String text) ? text : null;
		String address = (details.get("address") instanceof String text) ? text : null;
		if (java.util.Set.of(Release.DOMAIN_READY, Release.DOMAIN_CLOUDFRONT, Release.DOMAIN_NOT_CHOSEN,
				Release.DOMAIN_NOT_BOUGHT, Release.DOMAIN_NAME_SERVERS, Release.NOT_VALID).contains(status)) {
			return new Domain(status, named, address, java.util.List.copyOf(servers));
		}
		System.err.println("The domain could not be chosen: " + message(outcome));
		return new Domain(this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.FAILED, named, null,
				java.util.List.of());
	}

	@Override
	public void showDomainPurchase(String domain) {
		if (!this.properties.isEmpty()) {
			// AWS Emulator has no console
			return;
		}
		WebWindow.get().openPage(REGISTER_DOMAIN_PAGE);
	}

	@Override
	public Ways administratorWays(Path folder) {
		if (!this.isConnected()) {
			return new Ways(Release.NOT_CONNECTED, java.util.List.of());
		}
		OfficeBuildTools.Outcome outcome = run(folder, "Reading the ways of making an administrator",
				(tools) -> tools.signInWays(null, this.properties, GoingLive::progress));
		String status = status(outcome);
		if ((outcome == null) || !outcome.isSuccess()) {
			if (Release.NOT_DEPLOYED.equals(status)) {
				return new Ways(Release.NOT_DEPLOYED, java.util.List.of());
			}
			System.err.println("The ways of making an administrator could not be read: " + message(outcome));
			return new Ways(this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.FAILED,
					java.util.List.of());
		}
		java.util.List<AdministratorWay> ways = new java.util.ArrayList<>();
		if (outcome.getDetails().get("ways") instanceof java.util.List<?> listed) {
			for (Object each : listed) {
				if (!(each instanceof java.util.Map<?, ?> way)) {
					continue;
				}
				java.util.List<AdministratorField> fields = new java.util.ArrayList<>();
				if (way.get("fields") instanceof java.util.List<?> given) {
					for (Object field : given) {
						if (field instanceof java.util.Map<?, ?> typed) {
							fields.add(new AdministratorField(String.valueOf(typed.get("name")),
									String.valueOf(typed.get("label")), Boolean.TRUE.equals(typed.get("secret"))));
						}
					}
				}
				Object address = way.get("signInAddress");
				ways.add(new AdministratorWay(String.valueOf(way.get("id")), String.valueOf(way.get("label")),
						(address instanceof String) ? (String) address : null, java.util.List.copyOf(fields)));
			}
		}
		return new Ways(Release.READ, ways);
	}

	@Override
	public void openSignIn(String address) {
		WebWindow.get().openPage(address);
	}

	@Override
	public String readCookies(String address) {
		return WebMcp.get().cookies(address);
	}

	@Override
	public Added addAdministrator(Path folder, String way, java.util.Map<String, String> answers, String cookies) {
		if (!this.isConnected()) {
			return new Added(Release.NOT_CONNECTED, null);
		}
		OfficeBuildTools.Outcome outcome = run(folder, "Making an administrator",
				(tools) -> tools.addAdministrator(way, answers, cookies, null, this.properties, GoingLive::progress));
		String status = status(outcome);
		if ((outcome != null) && outcome.isSuccess()) {
			return new Added(Release.ADDED, null);
		} else if (Release.NOT_VALID.equals(status)) {
			return new Added(Release.NOT_VALID, message(outcome));
		} else if (Release.NOT_SIGNED_IN.equals(status) || Release.NO_SUCH_WAY.equals(status)
				|| Release.NOT_DEPLOYED.equals(status)) {
			return new Added(status, null);
		}
		System.err.println("The administrator could not be made: " + status);
		return new Added(this.isNotConnected(outcome) ? Release.NOT_CONNECTED : Release.FAILED, null);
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
	 * @return {@link Release.Parts}, or <code>null</code> when it does not tell
	 *         parts.
	 */
	static Release.Parts parts(String message) {
		java.util.regex.Matcher matcher = PARTS.matcher(message);
		return matcher.matches()
				? new Release.Parts(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)))
				: null;
	}

	/**
	 * Writes what OfficeBuild is doing, for whoever looks after OfficeAssistant.
	 */
	private static void progress(String message) {
		System.out.println("Going live: " + message);
	}

}
