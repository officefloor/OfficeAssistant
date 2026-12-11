package net.officefloor.assistant;

import net.officefloor.OfficeFloorMain;

/**
 * Starts OfficeAssistant: its own MCP server for the AI, then the web server
 * of its page.
 *
 * @author Daniel Sagenschneider
 */
public class OfficeAssistantMain {

	/**
	 * Starts OfficeAssistant.
	 *
	 * @param args Arguments, as for {@link OfficeFloorMain}.
	 * @throws Exception If fails to start.
	 */
	public static void main(String... args) throws Exception {
		AwsReadOnly.ready();
		WebMcp.startInBackground();
		OfficeFloorMain.main(args);
	}

}
