package net.officefloor.assistant;

/**
 * <p>
 * How the release run is tuned, as OfficeBootstrap's configuration gives it, so
 * it is tuned for everyone without a release of OfficeAssistant.
 * <p>
 * A value missing or not valid is taken as its default, so OfficeAssistant
 * always releases.
 *
 * @param warnLines      Lines a prototype changes from which it is warned of as
 *                       large, as releasing it uses more of the person's AI
 *                       allowance and gives more to check.
 * @param followUp       Least severity of a finding not fixed that gets one
 *                       follow up turn, and fails the security stage when still
 *                       not fixed.
 * @param reviewFixLines Most lines final review's fixes may change in all, from
 *                       the release candidate. More goes back to prototyping,
 *                       guarding the clean code from churn.
 * @author Daniel Sagenschneider
 */
public record ReleaseSettings(long warnLines, String followUp, long reviewFixLines) {

	/**
	 * Environment variable giving {@link #warnLines()}.
	 */
	public static final String WARN_LINES_VARIABLE = "OFFICEASSISTANT_RELEASE_WARN_LINES";

	/**
	 * Environment variable giving {@link #followUp()}.
	 */
	public static final String FOLLOW_UP_VARIABLE = "OFFICEASSISTANT_RELEASE_FOLLOW_UP";

	/**
	 * Environment variable giving {@link #reviewFixLines()}.
	 */
	public static final String REVIEW_FIX_LINES_VARIABLE = "OFFICEASSISTANT_REVIEW_FIX_LINES";

	/**
	 * Default {@link #warnLines()}.
	 */
	public static final long DEFAULT_WARN_LINES = 1000;

	/**
	 * Default {@link #followUp()}.
	 */
	public static final String DEFAULT_FOLLOW_UP = "high";

	/**
	 * Default {@link #reviewFixLines()}.
	 */
	public static final long DEFAULT_REVIEW_FIX_LINES = 200;

	/**
	 * Most lines that may be given, so a mistake never turns a limit off by
	 * overflowing.
	 */
	private static final long MAX_LINES = 1_000_000;

	/**
	 * The defaults.
	 */
	public static final ReleaseSettings DEFAULT = new ReleaseSettings(DEFAULT_WARN_LINES, DEFAULT_FOLLOW_UP,
			DEFAULT_REVIEW_FIX_LINES);

	/**
	 * Instantiate, with the default limit on final review's fixes.
	 *
	 * @param warnLines {@link #warnLines()}.
	 * @param followUp  {@link #followUp()}.
	 */
	public ReleaseSettings(long warnLines, String followUp) {
		this(warnLines, followUp, DEFAULT_REVIEW_FIX_LINES);
	}

	/**
	 * Obtains the settings, as OfficeBootstrap gave them.
	 *
	 * @return {@link ReleaseSettings}.
	 */
	public static ReleaseSettings of() {
		return of(System.getenv(WARN_LINES_VARIABLE), System.getenv(FOLLOW_UP_VARIABLE),
				System.getenv(REVIEW_FIX_LINES_VARIABLE));
	}

	/**
	 * Obtains the settings from their values, with the default limit on final
	 * review's fixes.
	 *
	 * @param warnLines Value of {@link #WARN_LINES_VARIABLE}, or
	 *                  <code>null</code>.
	 * @param followUp  Value of {@link #FOLLOW_UP_VARIABLE}, or
	 *                  <code>null</code>.
	 * @return {@link ReleaseSettings}.
	 */
	static ReleaseSettings of(String warnLines, String followUp) {
		return of(warnLines, followUp, null);
	}

	/**
	 * Obtains the settings from their values.
	 *
	 * @param warnLines      Value of {@link #WARN_LINES_VARIABLE}, or
	 *                       <code>null</code>.
	 * @param followUp       Value of {@link #FOLLOW_UP_VARIABLE}, or
	 *                       <code>null</code>.
	 * @param reviewFixLines Value of {@link #REVIEW_FIX_LINES_VARIABLE}, or
	 *                       <code>null</code>.
	 * @return {@link ReleaseSettings}.
	 */
	static ReleaseSettings of(String warnLines, String followUp, String reviewFixLines) {
		long lines = lines(WARN_LINES_VARIABLE, warnLines, DEFAULT_WARN_LINES);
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
		long fixLines = lines(REVIEW_FIX_LINES_VARIABLE, reviewFixLines, DEFAULT_REVIEW_FIX_LINES);
		return new ReleaseSettings(lines, severity, fixLines);
	}

	/**
	 * Reads a number of lines, from 1 to {@link #MAX_LINES}, else the default.
	 */
	private static long lines(String variable, String value, long defaultLines) {
		if ((value == null) || value.isBlank()) {
			return defaultLines;
		}
		String given = value.strip();
		if (given.matches("\\d{1,7}") && (Long.parseLong(given) >= 1) && (Long.parseLong(given) <= MAX_LINES)) {
			return Long.parseLong(given);
		}
		System.err.println(variable + " is not a number of lines, so " + defaultLines + " is used");
		return defaultLines;
	}

}
