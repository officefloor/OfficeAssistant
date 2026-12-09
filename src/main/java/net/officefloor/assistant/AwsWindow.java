package net.officefloor.assistant;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * The window where the person signs in to AWS, or makes an AWS account, apart
 * from the web window.
 * <p>
 * It has its own profile, so AWS's sign in is never in the browser that goes
 * to other sites, where a page might try to take it. It listens for no remote
 * debugging, so nothing drives it: not the AI, nor anything in the container.
 * Only the person uses it.
 *
 * @author Daniel Sagenschneider
 */
public class AwsWindow extends DisplayWindow {

	/**
	 * Class of the window on the display.
	 */
	static final String WINDOW_CLASS = "OfficeAssistantAws";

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
		super(profile, WINDOW_CLASS, 0, "The AWS window");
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
