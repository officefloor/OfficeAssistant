package net.officefloor.assistant;

/**
 * <p>
 * How the release run is tuned, as OfficeBootstrap's configuration gives it, so
 * it is tuned for everyone without a release of OfficeAssistant.
 * <p>
 * A value missing or not valid is taken as its default, so OfficeAssistant
 * always releases.
 *
 * @param warnLines Lines a prototype changes from which it is warned of as
 *                  large, as releasing it uses more of the person's AI
 *                  allowance and gives more to check.
 * @param followUp  Least severity of a finding not fixed that gets one follow
 *                  up turn, and fails the security stage when still not fixed.
 * @author Daniel Sagenschneider
 */
public record ReleaseSettings(long warnLines, String followUp) {

	/**
	 * Environment variable giving {@link #warnLines()}.
	 */
	public static final String WARN_LINES_VARIABLE = "OFFICEASSISTANT_RELEASE_WARN_LINES";

	/**
	 * Environment variable giving {@link #followUp()}.
	 */
	public static final String FOLLOW_UP_VARIABLE = "OFFICEASSISTANT_RELEASE_FOLLOW_UP";

	/**
	 * Default {@link #warnLines()}.
	 */
	public static final long DEFAULT_WARN_LINES = 1000;

	/**
	 * Default {@link #followUp()}.
	 */
	public static final String DEFAULT_FOLLOW_UP = "high";

	/**
	 * Most lines that may be warned at, so a mistake never turns the warning
	 * off by overflowing.
	 */
	private static final long MAX_WARN_LINES = 1_000_000;

	/**
	 * The defaults.
	 */
	public static final ReleaseSettings DEFAULT = new ReleaseSettings(DEFAULT_WARN_LINES, DEFAULT_FOLLOW_UP);

	/**
	 * Obtains the settings, as OfficeBootstrap gave them.
	 *
	 * @return {@link ReleaseSettings}.
	 */
	public static ReleaseSettings of() {
		return of(System.getenv(WARN_LINES_VARIABLE), System.getenv(FOLLOW_UP_VARIABLE));
	}

	/**
	 * Obtains the settings.
	 *
	 * @param warnLines Lines warned at, or <code>null</code>.
	 * @param followUp  Severity followed up, or <code>null</code>.
	 * @return {@link ReleaseSettings}.
	 */
	static ReleaseSettings of(String warnLines, String followUp) {
		long lines = DEFAULT_WARN_LINES;
		if ((warnLines != null) && !warnLines.isBlank()) {
			String value = warnLines.strip();
			if (value.matches("\\d{1,7}") && (Long.parseLong(value) >= 1)
					&& (Long.parseLong(value) <= MAX_WARN_LINES)) {
				lines = Long.parseLong(value);
			} else {
				System.err.println(WARN_LINES_VARIABLE + " is not a number of lines, so " + DEFAULT_WARN_LINES
						+ " is used");
			}
		}
		String severity = DEFAULT_FOLLOW_UP;
		if ((followUp != null) && !followUp.isBlank()) {
			String value = followUp.strip();
			if (Release.SEVERITIES.contains(value)) {
				severity = value;
			} else {
				System.err.println(FOLLOW_UP_VARIABLE + " is not one of " + Release.SEVERITIES + ", so "
						+ DEFAULT_FOLLOW_UP + " is used");
			}
		}
		return new ReleaseSettings(lines, severity);
	}

}
