package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * <p>
 * The AWS window, where the person signs in to their AWS account as its root
 * user, for what only root may do, such as moving from AWS's Free account plan
 * in Billing. OfficeAssistant's own connection, and the person's day to day
 * work in AWS, are as an administrator in the web window instead.
 * <p>
 * It has its own profile, so the root sign in is kept apart from browsing the
 * web, and from the administrator's sign in, where a page might try to take
 * it. Only the person uses it.
 * <p>
 * It listens for remote debugging on <code>127.0.0.1</code> inside the
 * container only, so the AI can see it to help the person: its snapshot and
 * screenshot alone, never clicking, typing or going anywhere, as
 * {@link WebMcp} offers.
 *
 * @author Daniel Sagenschneider
 */
public class AwsWindow extends DisplayWindow {

	/**
	 * Class of the window on the display.
	 */
	static final String WINDOW_CLASS = "OfficeAssistantAws";

	/**
	 * Port the window's browser listens on for remote debugging, on
	 * <code>127.0.0.1</code> inside the container only, never published.
	 */
	static final int DEBUGGING_PORT = 9225;

	/**
	 * Singleton used by the web server.
	 */
	private static AwsWindow singleton = null;

	/**
	 * Obtains the AWS window.
	 *
	 * @return {@link AwsWindow}.
	 */
	public static synchronized AwsWindow get() {
		if (singleton == null) {
			singleton = new AwsWindow(Path.of(System.getProperty("user.home"), ".config", "officeassistant", "aws"));
			Runtime.getRuntime().addShutdownHook(new Thread(singleton::close, "Close the AWS window"));
		}
		return singleton;
	}

	/**
	 * Instantiate.
	 *
	 * @param profile Folder of the window's own profile.
	 */
	AwsWindow(Path profile) {
		super(profile, WINDOW_CLASS, DEBUGGING_PORT, "The AWS window");
	}

	/**
	 * Obtains the command opening a page in the window while it is open, which
	 * the browser hands to the window already open.
	 *
	 * @param address Address of the page.
	 * @return Command.
	 */
	List<String> another(String address) {
		return List.of("chromium", "--no-sandbox", "--test-type", "--class=" + WINDOW_CLASS,
				"--user-data-dir=" + this.profile, address);
	}

	/**
	 * Opens a page, opening the window if not open, and brings it in front.
	 *
	 * @param address Address of the page, such as AWS's sign in.
	 */
	public synchronized void openPage(String address) {
		if (!this.isOpen()) {
			// A browser, with its address bar, so the person sees it is AWS
			this.show(List.of(), address);
			return;
		}
		try {
			ProcessBuilder builder = new ProcessBuilder(this.another(address)).redirectErrorStream(true)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.environment().put("DISPLAY", DISPLAY);
			builder.start();
		} catch (IOException ex) {
			System.err.println("The AWS window could not open the page");
			return;
		}
		this.raise();
	}

}
