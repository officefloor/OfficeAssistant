package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link TestsLogic}.
 *
 * @author Daniel Sagenschneider
 */
public class TestsLogicTest {

	@TempDir
	Path folder;

	@Test
	public void nothingBeforeTheFirstRun() {
		assertEquals(new TestsLogic.View(null, null, null, null, null), TestsLogic.read(this.folder));
	}

	@Test
	public void countedThenKnown() throws Exception {
		Files.writeString(this.folder.resolve("tests.json"),
				"{\"run\":\"5\",\"kind\":\"before\",\"state\":\"running\",\"java\":{\"passed\":12,\"failed\":1}}");
		assertEquals(new TestsLogic.View("5", "before", "running", null, new TestsLogic.Counted(12, 1)),
				TestsLogic.read(this.folder));

		// Of an earlier run, so not shown
		Files.writeString(this.folder.resolve("blackbox.json"), "{\"run\":\"4\",\"total\":9,\"passed\":9}");
		assertEquals(null, TestsLogic.read(this.folder).known());

		Files.writeString(this.folder.resolve("blackbox.json"),
				"{\"run\":\"5\",\"state\":\"running\",\"total\":52,\"passed\":23,\"failed\":1,\"skipped\":0}");
		assertEquals(new TestsLogic.Known(52, 23, 1, 0), TestsLogic.read(this.folder).known());
	}

	@Test
	public void halfWrittenIsReadNextTime() throws Exception {
		Files.writeString(this.folder.resolve("tests.json"), "{\"run\":\"5\",\"kind");
		assertEquals(new TestsLogic.View(null, null, null, null, null), TestsLogic.read(this.folder));
	}

}
