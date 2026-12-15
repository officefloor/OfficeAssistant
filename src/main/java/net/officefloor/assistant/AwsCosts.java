package net.officefloor.assistant;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.officefloor.build.mcp.Maven;
import net.officefloor.build.mcp.OfficeBuildTools;
import net.officefloor.build.mcp.PasswordPage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * <p>
 * The account's running costs, as AWS gives them, read by OfficeBuild's
 * <code>officebuild:costs</code> into a file in the settings folder, which
 * OfficeBuild's MCP server gives the AI with <code>costs</code>.
 * <p>
 * They are read while connected, the first time OfficeAssistant is opened each
 * day, so AWS is asked nothing more that day. They are read with the person's
 * full sign in, as the narrow role hides which sign up made the account.
 * <p>
 * An account from AWS's new sign up keeps its costs on AWS's Billing page,
 * which only the person sees, so the menu's Costs opens it in the web window,
 * where the person signed in to AWS.
 *
 * @author Daniel Sagenschneider
 */
public class AwsCosts {

	/**
	 * Status of costs on AWS's Billing page.
	 */
	public static final String BILLING_PAGE = "billing_page";

	/**
	 * Status of costs not read.
	 */
	public static final String NOT_READ = "not_read";

	/**
	 * The costs, as the page is given them.
	 *
	 * @param status  {@link #BILLING_PAGE} or {@link #NOT_READ}.
	 * @param address Address of AWS's Billing page, or <code>null</code>.
	 */
	public record View(String status, String address) {
	}

	/**
	 * Reads the costs into the file, answering the status read.
	 */
	interface Reader {

		/**
		 * Reads the costs.
		 *
		 * @param folder Folder of the project to read them with.
		 * @param file   File to keep them in.
		 * @return Status read, or <code>null</code> if not read.
		 */
		String read(Path folder, Path file);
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
			singleton = new AwsCosts(file(Path.of(System.getProperty("user.home"))), GoingLive::isAwsConnected,
					() -> Projects.get().activeFolder(), reader(System.getenv(GoingLive.EMULATOR_VARIABLE)),
					(address) -> WebWindow.get().openPage(address), Clock.systemDefaultZone(), (read) -> {
						Thread thread = new Thread(read, "Read the costs");
						thread.setDaemon(true);
						thread.start();
					});
		}
		return singleton;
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

	/**
	 * Reads with OfficeBuild's <code>officebuild:costs</code>.
	 *
	 * @param emulatorPort Port of AWS Emulator standing in for AWS, or
	 *                     <code>null</code> for AWS.
	 * @return {@link Reader}.
	 */
	static Reader reader(String emulatorPort) {
		return (folder, file) -> {
			Map<String, String> properties = new java.util.HashMap<>();
			properties.put("officebuild.costsFile", file.toString());
			if ((emulatorPort != null) && !emulatorPort.isBlank()) {
				properties.put("officebuild.emulatorPort", emulatorPort.strip());
			}
			try (PasswordPage passwords = new PasswordPage()) {
				// The full sign in, as the narrow role hides which sign up made the account
				OfficeBuildTools.Outcome outcome = new OfficeBuildTools(folder, Maven.installed(), passwords)
						.readCosts(null, properties, (message) -> {
						});
				Object status = outcome.getDetails().get("status");
				return (status == null) ? null : String.valueOf(status);
			} catch (Exception ex) {
				System.err.println("Reading the costs failed: " + ex.getMessage());
				return null;
			}
		};
	}

	private static final JsonMapper mapper = JsonMapper.builder().build();

	private final Path file;

	private final BooleanSupplier connected;

	private final Supplier<Path> folder;

	private final Reader reader;

	private final Consumer<String> opener;

	private final Clock clock;

	private final Consumer<Runnable> background;

	/**
	 * Whether the costs are being read.
	 */
	private boolean isReading = false;

	/**
	 * Instantiate.
	 *
	 * @param file       File keeping the costs.
	 * @param connected  Indicates whether connected to AWS.
	 * @param folder     Folder of the project worked on, or <code>null</code>.
	 * @param reader     {@link Reader}.
	 * @param opener     Opens a page in the web window.
	 * @param clock      {@link Clock}, whose zone says when a day starts.
	 * @param background Runs the reading in the background.
	 */
	AwsCosts(Path file, BooleanSupplier connected, Supplier<Path> folder, Reader reader, Consumer<String> opener,
			Clock clock, Consumer<Runnable> background) {
		this.file = file;
		this.connected = connected;
		this.folder = folder;
		this.reader = reader;
		this.opener = opener;
		this.clock = clock;
		this.background = background;
	}

	/**
	 * Obtains the file keeping the costs, for OfficeBuild's MCP server.
	 *
	 * @return File.
	 */
	public Path getFile() {
		return this.file;
	}

	/**
	 * Obtains the costs, reading them in the background while connected if not
	 * yet read today.
	 *
	 * @return {@link View}.
	 */
	public View view() {
		JsonNode kept = this.kept();
		if (this.connected.getAsBoolean() && !this.isReadToday(kept)) {
			this.readInBackground();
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
	public void forget() {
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
	 * Reads the costs in the background, once at a time.
	 */
	private void readInBackground() {
		Path folder = this.folder.get();
		if (folder == null) {
			return; // read once there is a project
		}
		synchronized (this) {
			if (this.isReading) {
				return;
			}
			this.isReading = true;
		}
		this.background.accept(() -> {
			try {
				this.reader.read(folder, this.file);
			} finally {
				synchronized (this) {
					this.isReading = false;
				}
			}
		});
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
