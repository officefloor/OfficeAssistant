package net.officefloor.assistant;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.officefloor.build.deployer.AccountBudget;
import net.officefloor.build.deployer.AwsAccess;
import net.officefloor.build.deployer.Costs;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * <p>
 * The account's running costs, as AWS gives them, kept in a file in the
 * settings folder, where <code>officebuild:costs</code> keeps them, which
 * OfficeBuild's MCP server gives the AI with <code>costs</code>.
 * <p>
 * An account from AWS's new sign up, known from who signed in, keeps its costs
 * on AWS's Billing page, which only the person sees, so the menu's Costs opens
 * it in the web window, where the person signed in to AWS. AWS is asked nothing.
 * <p>
 * Any other account's are read from its running budget with OfficeBuild's
 * {@link Costs}, which costs nothing, while connected the first time each day,
 * or once another account signed in. They are read behind what is shown, so the
 * page never waits on AWS.
 *
 * @author Daniel Sagenschneider
 */
public class AwsCosts {

	/**
	 * Status of costs on AWS's Billing page.
	 */
	public static final String BILLING_PAGE = Costs.BILLING_PAGE;

	/**
	 * Status of costs not read.
	 */
	public static final String NOT_READ = Costs.NOT_READ;

	/**
	 * Status of the costs read, with the figures of the running budget.
	 */
	public static final String READ = AccountBudget.READ;

	/**
	 * Status of an account with no running budget.
	 */
	public static final String NO_BUDGET = AccountBudget.NO_BUDGET;

	/**
	 * Status of the running budget not set, as no longer connected to AWS.
	 */
	public static final String NOT_CONNECTED = Release.NOT_CONNECTED;

	/**
	 * Longest before AWS is asked again, once it could not be read.
	 */
	static final Duration TRY_AGAIN = Duration.ofMinutes(10);

	/**
	 * Asks AWS of the account.
	 */
	interface Aws {

		/**
		 * Reads the costs.
		 *
		 * @param principal Who signed in, as an ARN.
		 * @param now       Time read.
		 * @return Costs, with <code>status</code>.
		 */
		Map<String, Object> read(String principal, Instant now);

		/**
		 * Sets the running budget.
		 *
		 * @param account Account.
		 * @param amount  Dollars a month.
		 * @param email   Where AWS emails, or <code>null</code> to keep it.
		 * @param now     Time.
		 * @return As {@link AccountBudget#set}.
		 */
		Map<String, Object> setBudget(String account, String amount, String email, Instant now);
	}

	/**
	 * AWS, as the person connected. Without an account to ask, as with AWS
	 * Emulator, the costs are not read.
	 */
	private static final Aws CONNECTED = new Aws() {

		@Override
		public Map<String, Object> read(String principal, Instant now) {
			AwsAccess access = AwsAccount.access();
			return (access == null) ? Map.of("status", NOT_READ, "read", now.toString())
					: Costs.read(access, principal, now);
		}

		@Override
		public Map<String, Object> setBudget(String account, String amount, String email, Instant now) {
			AwsAccess access = AwsAccount.access();
			return (access == null) ? Map.of("status", NOT_CONNECTED)
					: AccountBudget.set(access, account, amount, email, now);
		}
	};

	/**
	 * Singleton used by the web server.
	 */
	private static AwsCosts singleton = null;

	/**
	 * Obtains the {@link AwsCosts}.
	 *
	 * @return {@link AwsCosts}.
	 */
	public static synchronized AwsCosts get() {
		if (singleton == null) {
			singleton = new AwsCosts(file(Path.of(System.getProperty("user.home"))), AwsCosts::connectedAs,
					(address) -> WebWindow.get().openPage(address), Clock.systemDefaultZone(), CONNECTED,
					AwsCosts::behind, new ReleaseAi(AiClient.getAiUrl()));
		}
		return singleton;
	}

	/**
	 * Obtains who is connected to AWS.
	 *
	 * @return Who signed in, as an ARN, or <code>null</code> if not connected.
	 */
	static String connectedAs() {
		try {
			AwsConnection.View view = AwsConnection.get().viewKnown();
			return "connected".equals(view.state()) ? view.principal() : null;
		} catch (RuntimeException ex) {
			return null;
		}
	}

	/**
	 * Obtains the file keeping the costs, in the settings folder, where
	 * <code>officebuild:costs</code> keeps them by default.
	 *
	 * @param home Settings folder.
	 * @return File.
	 */
	static Path file(Path home) {
		return home.resolve(".officebuild").resolve("costs.json");
	}

	private static final JsonMapper mapper = JsonMapper.builder().build();

	private final Path file;

	private final Supplier<String> connected;

	private final Consumer<String> opener;

	private final Clock clock;

	private final Aws aws;

	private final Executor executor;

	private final Release.Ai ai;

	/**
	 * Whether AWS is being asked.
	 */
	private boolean isReading = false;

	/**
	 * When AWS could not be read, and of which account.
	 */
	private Instant failed = null;

	private String failedAccount = null;

	/**
	 * Whether the AI is being asked about the costs, and what it last said.
	 */
	private boolean isAdvising = false;

	private String advice = null;

	/**
	 * Instantiate.
	 *
	 * @param file      File keeping the costs.
	 * @param connected Who is connected to AWS, as an ARN, or <code>null</code>
	 *                  if not connected.
	 * @param opener    Opens a page in the web window.
	 * @param clock     {@link Clock}, whose zone says when a day starts.
	 * @param aws       {@link Aws}.
	 * @param executor  Runs what takes a while.
	 * @param ai        Asked about the costs.
	 */
	AwsCosts(Path file, Supplier<String> connected, Consumer<String> opener, Clock clock, Aws aws,
			Executor executor, Release.Ai ai) {
		this.file = file;
		this.connected = connected;
		this.opener = opener;
		this.clock = clock;
		this.aws = aws;
		this.executor = executor;
		this.ai = ai;
	}

	private static void behind(Runnable task) {
		Thread thread = new Thread(task, "AWS costs");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * Obtains the costs as the page is given them, reading them again behind it
	 * while connected if not read today, or read of another account.
	 *
	 * @return Costs, with <code>status</code>, whether AWS is being asked as
	 *         <code>reading</code>, and what the AI said of them.
	 */
	public Map<String, Object> view() {
		String principal = this.connected.get();
		boolean isRead = false;
		Map<String, Object> view;
		synchronized (this) {
			JsonNode kept = this.kept();
			if (principal != null) {
				if (Costs.isNewSignUp(principal)) {
					// Known from who signed in, so nothing to wait for
					if (!this.isReadToday(kept) || !BILLING_PAGE.equals(status(kept))) {
						kept = this.keep(Costs.of(principal, this.clock.instant()));
					}
				} else {
					String account = Costs.account(principal);
					boolean isTheirs = isOf(kept, account);
					if ((!isTheirs || !this.isReadToday(kept)) && !this.isReading && !this.isFailedLately(account)) {
						this.isReading = true;
						isRead = true;
					}
					kept = isTheirs ? kept : null; // another account's are never shown
				}
			}
			view = this.view(kept);
		}
		if (isRead) {
			this.executor.execute(() -> {
				try {
					this.read(principal);
				} finally {
					synchronized (this) {
						this.isReading = false;
					}
				}
			});
		}
		return view;
	}

	/**
	 * Obtains what was kept as the page is given it, without the account.
	 */
	private Map<String, Object> view(JsonNode kept) {
		Map<String, Object> view = new LinkedHashMap<>();
		if (kept == null) {
			view.put("status", NOT_READ);
		} else {
			kept.properties().forEach((entry) -> view.put(entry.getKey(), entry.getValue()));
			view.remove("account");
			view.put("status", status(kept));
		}
		if (this.isReading) {
			view.put("reading", true);
		}
		if (this.isAdvising) {
			view.put("advising", true);
		}
		if (this.advice != null) {
			view.put("advice", this.advice);
		}
		return view;
	}

	/**
	 * Reads the costs from AWS now, keeping them should the same person still be
	 * connected.
	 *
	 * @return Status, or {@link #NOT_READ} if AWS could not be read.
	 */
	private String read(String principal) {
		Map<String, Object> costs;
		try {
			costs = new LinkedHashMap<>(this.aws.read(principal, this.clock.instant()));
			costs.put("account", Costs.account(principal));
		} catch (RuntimeException ex) {
			System.err.println("The costs could not be read: " + ex.getMessage());
			synchronized (this) {
				this.failed = this.clock.instant();
				this.failedAccount = Costs.account(principal);
			}
			return NOT_READ;
		}
		String now = this.connected.get();
		synchronized (this) {
			this.failed = null;
			if (principal.equals(now)) {
				this.keep(costs);
			}
		}
		return String.valueOf(costs.get("status"));
	}

	/**
	 * Indicates whether the account is known to have no running budget, asking
	 * AWS now, so the first release asks the person for it.
	 *
	 * @return <code>true</code> if known to have none.
	 */
	public boolean isBudgetNeeded() {
		String principal = this.connected.get();
		return (principal != null) && !Costs.isNewSignUp(principal) && NO_BUDGET.equals(this.read(principal));
	}

	/**
	 * Sets the running budget, then reads the costs again so they are of it.
	 *
	 * @param amount Dollars a month.
	 * @param email  Where AWS emails, or <code>null</code> to keep it.
	 * @return Status: {@link AccountBudget#SET}, or why it was not:
	 *         {@link AccountBudget#NOT_AN_AMOUNT},
	 *         {@link AccountBudget#NOT_AN_EMAIL}, {@link #NOT_CONNECTED},
	 *         {@link #BILLING_PAGE} or {@link AccountBudget#FAILED}.
	 */
	public String setBudget(String amount, String email) {
		String principal = this.connected.get();
		String account = Costs.account(principal);
		if (account == null) {
			return NOT_CONNECTED;
		} else if (Costs.isNewSignUp(principal)) {
			return BILLING_PAGE;
		}
		Map<String, Object> answer;
		try {
			answer = this.aws.setBudget(account, amount, email, this.clock.instant());
		} catch (RuntimeException ex) {
			answer = Map.of("status", AccountBudget.FAILED, "message", String.valueOf(ex.getMessage()));
		}
		String status = String.valueOf(answer.get("status"));
		if (AccountBudget.SET.equals(status)) {
			this.read(principal);
		} else if (AccountBudget.FAILED.equals(status)) {
			System.err.println("The running budget could not be set: " + answer.get("message"));
		}
		return status;
	}

	/**
	 * What the AI is asked of the costs.
	 */
	static final String ADVICE = "The person asks about what their application costs to run on AWS, from See your"
			+ " costs, in the menu. Ask the tool costs for the figures, which are AWS's own, and say only those, never"
			+ " a guess. Look around their account with the tools named web.aws_console_ if it helps you see what is"
			+ " growing. Say in plain words, as they may know nothing of AWS, whether their costs are fine, what is"
			+ " growing, and what could be done, such as keeping what is asked for often. Say plainly when it needs a"
			+ " person who knows AWS well. Change nothing in the project, and nothing in AWS.";

	/**
	 * Said when the AI could not answer, such as being signed out.
	 */
	static final String ADVICE_FAILED = Release.ADVICE_FAILED;

	/**
	 * Asks the AI about the costs, which {@link #view()} then gives what it
	 * says.
	 *
	 * @param project Project the AI is asked in.
	 */
	public void advise(String project) {
		synchronized (this) {
			if (this.isAdvising) {
				return;
			}
			this.isAdvising = true;
			this.advice = null;
		}
		this.executor.execute(() -> {
			String said = null;
			try {
				said = this.ai.turn(project, ADVICE).said();
			} catch (RuntimeException ex) {
				System.err.println("The AI could not be asked of the costs: " + ex.getMessage());
			} finally {
				synchronized (this) {
					this.isAdvising = false;
					this.advice = ((said == null) || said.isBlank()) ? ADVICE_FAILED : said.strip();
				}
			}
		});
	}

	/**
	 * Opens AWS's Billing page in the web window: of an account from the new
	 * sign up, else in the account's own console.
	 *
	 * @return Status, {@link #BILLING_PAGE} if opened, otherwise
	 *         {@link #NOT_READ}.
	 */
	public String open() {
		String principal = this.connected.get();
		if (principal == null) {
			return NOT_READ;
		}
		this.opener.accept(Costs.isNewSignUp(principal) ? Costs.BILLING_PAGE_ADDRESS : CONSOLE_BILLING);
		return BILLING_PAGE;
	}

	/**
	 * Billing in AWS's console.
	 */
	static final String CONSOLE_BILLING = "https://console.aws.amazon.com/billing/home";

	/**
	 * Forgets the costs, as when disconnected, so another account's are never
	 * shown.
	 */
	public synchronized void forget() {
		this.failed = null;
		this.advice = null;
		try {
			Files.deleteIfExists(this.file);
		} catch (java.io.IOException ex) {
			System.err.println("The costs could not be forgotten: " + ex.getMessage());
		}
	}

	/**
	 * Keeps the costs.
	 */
	private JsonNode keep(Map<String, Object> costs) {
		try {
			Costs.keep(this.file, costs);
		} catch (java.io.IOException ex) {
			System.err.println("The costs could not be kept: " + ex.getMessage());
		}
		return mapper.valueToTree(costs);
	}

	private static String status(JsonNode kept) {
		String status = (kept == null) ? "" : kept.path("status").asString("");
		return Set.of(BILLING_PAGE, READ, NO_BUDGET).contains(status) ? status : NOT_READ;
	}

	private static boolean isOf(JsonNode kept, String account) {
		return (kept != null) && (account != null) && account.equals(kept.path("account").asString(null));
	}

	private boolean isFailedLately(String account) {
		return (this.failed != null) && java.util.Objects.equals(account, this.failedAccount)
				&& this.clock.instant().isBefore(this.failed.plus(TRY_AGAIN));
	}

	/**
	 * Reads the costs kept, or <code>null</code> if none or unreadable.
	 */
	private JsonNode kept() {
		try {
			return Files.isRegularFile(this.file) ? mapper.readTree(Files.readString(this.file)) : null;
		} catch (Exception ex) {
			return null;
		}
	}

	/**
	 * Indicates whether the costs kept were read today.
	 */
	private boolean isReadToday(JsonNode kept) {
		if (kept == null) {
			return false;
		}
		try {
			LocalDate read = Instant.parse(kept.path("read").asString("")).atZone(this.clock.getZone()).toLocalDate();
			return !read.isBefore(LocalDate.now(this.clock));
		} catch (RuntimeException ex) {
			return false;
		}
	}

}
