package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Tests the {@link Person} each change is made under.
 *
 * @author Daniel Sagenschneider
 */
public class PersonTest {

	@Test
	public void asOfficeBootstrapGives() {
		Person person = Person.of("daniel", "Daniel Sagenschneider", "assistant");
		assertEquals("daniel", person.login());
		assertEquals("Daniel Sagenschneider", person.name());
		assertEquals("daniel-claude@officefloor", person.email("claude"));
		assertEquals("daniel-officeassistant@officefloor", person.email(Person.OFFICEASSISTANT));
	}

	@Test
	public void loginWhenNoName() {
		assertEquals("jsmith", Person.of("jsmith", null, "assistant").name());
		assertEquals("jsmith", Person.of("jsmith", "  ", "assistant").name());
		assertEquals("jsmith", Person.of("jsmith", "Jo\u0007Smith", "assistant").name());
	}

	@Test
	public void fallbackWhenNotGiven() {
		// Run without OfficeBootstrap, such as by run-image.sh without the variables
		Person person = Person.of(null, null, "assistant");
		assertEquals("assistant", person.login());
		assertEquals("assistant", person.name());
		assertEquals("person", Person.of("", "", "").login());
	}

	@Test
	public void emailIsSafe() {
		// A Windows login with a domain and spaces
		Person person = Person.of("OFFICE\\Jo Smith", "Jo Smith", "assistant");
		assertEquals("office-jo-smith", person.login());
		assertEquals("office-jo-smith-gemini@officefloor", person.email("Gemini"));
		assertEquals("office-jo-smith-officeassistant@officefloor", person.email(null));
	}

}
