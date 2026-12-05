package net.officefloor.assistant;

import java.util.Locale;

/**
 * <p>
 * The person using OfficeAssistant, as OfficeBootstrap read them from their
 * computer, so each change is made under the person who asked for it.
 * <p>
 * The AI makes the changes, so it is named in the email of each commit it
 * makes, such as <code>daniel-claude@officefloor</code>. The email can receive
 * no mail, so the person is never asked for an address.
 *
 * @param login Person's login on their computer, made safe for an email.
 * @param name  Person's full name, or their login when it is not known.
 *
 * @author Daniel Sagenschneider
 */
public record Person(String login, String name) {

	/**
	 * Environment variable with the person's login, from OfficeBootstrap.
	 */
	public static final String LOGIN_VARIABLE = "OFFICEASSISTANT_PERSON_LOGIN";

	/**
	 * Environment variable with the person's full name, from OfficeBootstrap.
	 */
	public static final String NAME_VARIABLE = "OFFICEASSISTANT_PERSON_NAME";

	/**
	 * Who makes the commits OfficeAssistant makes by itself, with no AI, such as
	 * starting a change.
	 */
	public static final String OFFICEASSISTANT = "officeassistant";

	/**
	 * Longest login or name kept.
	 */
	private static final int MAX_LENGTH = 100;

	/**
	 * Obtains the person, as OfficeBootstrap gave them.
	 *
	 * @return {@link Person}.
	 */
	public static Person of() {
		return of(System.getenv(LOGIN_VARIABLE), System.getenv(NAME_VARIABLE), System.getProperty("user.name"));
	}

	/**
	 * Obtains the person.
	 *
	 * @param login    Login, or <code>null</code>.
	 * @param name     Full name, or <code>null</code>.
	 * @param fallback Login when none is given, such as when run without
	 *                 OfficeBootstrap.
	 * @return {@link Person}.
	 */
	static Person of(String login, String name, String fallback) {
		String safeLogin = safe(login);
		if (safeLogin.isEmpty()) {
			safeLogin = safe(fallback);
		}
		if (safeLogin.isEmpty()) {
			safeLogin = "person";
		}
		String fullName = (name == null) ? "" : name.strip();
		if (fullName.isEmpty() || (fullName.length() > MAX_LENGTH)
				|| fullName.chars().anyMatch((character) -> Character.isISOControl(character))) {
			fullName = safeLogin;
		}
		return new Person(safeLogin, fullName);
	}

	/**
	 * Makes a login safe for an email: lower case letters, digits, dots,
	 * underscores and hyphens.
	 */
	private static String safe(String login) {
		if (login == null) {
			return "";
		}
		String safe = login.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-")
				.replaceAll("^[.-]+|[.-]+$", "");
		return (safe.length() > MAX_LENGTH) ? safe.substring(0, MAX_LENGTH) : safe;
	}

	/**
	 * Obtains the email for commits made for this person.
	 *
	 * @param maker Who makes the change: the AI's provider, such as
	 *              <code>claude</code>, or {@link #OFFICEASSISTANT}.
	 * @return Email.
	 */
	public String email(String maker) {
		String safeMaker = safe(maker);
		return this.login + "-" + (safeMaker.isEmpty() ? OFFICEASSISTANT : safeMaker) + "@officefloor";
	}

}
