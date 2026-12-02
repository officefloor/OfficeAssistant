package net.officefloor.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.officefloor.web.ObjectResponse;

/**
 * Answers <code>GET /api/status</code>: the version, and whether the folders
 * kept on the person's computer can be written to.
 *
 * @author Daniel Sagenschneider
 */
public class StatusLogic {

	/**
	 * Environment variable naming the work folder.
	 */
	public static final String WORK_ENVIRONMENT_VARIABLE = "OFFICEASSISTANT_WORK";

	/**
	 * Work folder when not named, as in the image.
	 */
	public static final String DEFAULT_WORK = "/work";

	/**
	 * Version shown when it could not be read.
	 */
	public static final String UNKNOWN = "unknown";

	/**
	 * Obtains the version of OfficeAssistant, written in while building.
	 *
	 * @return Version of OfficeAssistant, or {@link #UNKNOWN}.
	 */
	public static String getVersion() {
		try (InputStream input = StatusLogic.class.getResourceAsStream("version.properties")) {
			if (input == null) {
				return UNKNOWN;
			}
			Properties properties = new Properties();
			properties.load(input);
			return properties.getProperty("version", UNKNOWN);
		} catch (IOException ex) {
			return UNKNOWN;
		}
	}

	/**
	 * Obtains the work folder.
	 *
	 * @return Work folder.
	 */
	public static Path getWorkFolder() {
		String work = System.getenv(WORK_ENVIRONMENT_VARIABLE);
		return Path.of(((work == null) || work.isBlank()) ? DEFAULT_WORK : work);
	}

	/**
	 * Describes a folder.
	 *
	 * @param folder Folder.
	 * @return {@link Status.Folder}.
	 */
	private static Status.Folder describe(Path folder) {
		return new Status.Folder(folder.toString(), Files.isDirectory(folder) && Files.isWritable(folder));
	}

	/**
	 * Obtains the status, for the page and for checking OfficeAssistant is ready.
	 *
	 * @return {@link Status}.
	 */
	public static Status status() {
		return new Status(getVersion(), System.getProperty("java.version"),
				describe(Path.of(System.getProperty("user.home"))), describe(getWorkFolder()));
	}

	/**
	 * Answers the status.
	 *
	 * @param response {@link ObjectResponse}.
	 */
	public void getStatus(ObjectResponse<Status> response) {
		response.send(status());
	}

}
