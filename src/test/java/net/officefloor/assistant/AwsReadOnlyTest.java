package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/**
 * Tests {@link AwsReadOnly}.
 *
 * @author Daniel Sagenschneider
 */
public class AwsReadOnlyTest {

	@Test
	public void onlyWhileConnected() {
		AtomicBoolean connected = new AtomicBoolean(false);
		AtomicInteger asked = new AtomicInteger();
		AwsReadOnly readOnly = new AwsReadOnly(connected::get, () -> {
			asked.incrementAndGet();
			return null;
		});
		assertFalse(readOnly.isAvailable());
		assertThrows(IOException.class, () -> readOnly.signIn("https://console.aws.amazon.com/"));
		assertTrue(asked.get() == 0, "The person's sign in is not used while disconnected");
		connected.set(true);
		assertTrue(readOnly.isAvailable());
	}

}
