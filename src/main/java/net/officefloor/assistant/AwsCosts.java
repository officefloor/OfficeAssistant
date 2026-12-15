package net.officefloor.assistant;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.officefloor.build.deployer.Costs;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * <p>
 * The account's running costs, as AWS gives them, kept in a file in the
 * settings folder, where <code>officebuild:costs</code> keeps them, which
 * OfficeBuild's MCP server gives the AI with <code>costs</code>.
 * <p>
 * They are worked out with OfficeBuild's {@link Costs} from who signed in, as
 * the connection already knows them, so AWS is asked nothing. An account from
 * AWS's new sign up keeps its costs on AWS's Billing page, which only the
 * person sees, so the menu's Costs opens it in the web window, where the person
 * signed in to AWS. They are kept again while connected the first time each
 * day, or once someone else signed in.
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
	 * The costs, as the page is given them.
	 *
	 * @param status  {@link #BILLING_PAGE} or {@link #NOT_READ}.
	 * @param address Address of AWS's Billing page, or <code>null</code>.
	 */
	public record View(String status, String address) {
	}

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
					(address) -> WebWindow.get().openPage(address), Clock.systemDefaultZone());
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
			AwsConnection.View view = AwsConnection.get().view();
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

	/**
	 * Instantiate.
	 *
	 * @param file      File keeping the costs.
	 * @param connected Who is connected to AWS, as an ARN, or <code>null</code>
	 *                  if not connected.
	 * @param opener    Opens a page in the web window.
	 * @param clock     {@link Clock}, whose zone says when a day starts.
	 */
	AwsCosts(Path file, Supplier<String> connected, Consumer<String> opener, Clock clock) {
		this.file = file;
		this.connected = connected;
		this.opener = opener;
		this.clock = clock;
	}

	/**
	 * Obtains the costs, keeping them again while connected if not kept today,
	 * or kept for someone else.
	 *
	 * @return {@link View}.
	 */
	public synchronized View view() {
		JsonNode kept = this.kept();
		String principal = this.connected.get();
		if (principal != null) {
			Map<String, Object> costs = Costs.of(principal, this.clock.instant());
			if (!this.isReadToday(kept) || !costs.get("status").equals(kept.path("status").asString(""))) {
				try {
					Costs.keep(this.file, costs);
					kept = mapper.valueToTree(costs);
				} catch (java.io.IOException ex) {
					System.err.println("The costs could not be kept: " + ex.getMessage());
				}
			}
		}
		if ((kept != null) && BILLING_PAGE.equals(kept.path("status").asString(""))) {
			return new View(BILLING_PAGE, kept.path("address").asString(null));
		}
		return new View(NOT_READ, null);
	}

	/**
	 * Opens AWS's Billing page in the web window, for an account whose costs are
	 * only there.
	 *
	 * @return Status, {@link #BILLING_PAGE} if opened, otherwise
	 *         {@link #NOT_READ}.
	 */
	public String open() {
		View view = this.view();
		if (!BILLING_PAGE.equals(view.status()) || (view.address() == null)) {
			return NOT_READ;
		}
		this.opener.accept(view.address());
		return BILLING_PAGE;
	}

	/**
	 * Forgets the costs, as when disconnected, so another account's are never
	 * shown.
	 */
	public synchronized void forget() {
		try {
			Files.deleteIfExists(this.file);
		} catch (java.io.IOException ex) {
			System.err.println("The costs could not be forgotten: " + ex.getMessage());
		}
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

	/**
	 * Gives the {@link View} as JSON, for its endpoint.
	 *
	 * @param view {@link View}.
	 * @return JSON.
	 */
	static Map<String, Object> json(View view) {
		Map<String, Object> json = new java.util.LinkedHashMap<>();
		json.put("status", view.status());
		if (view.address() != null) {
			json.put("address", view.address());
		}
		return json;
	}

}
