package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link Git}.
 *
 * @author Daniel Sagenschneider
 */
public class GitTest {

	private static final Git.Author AUTHOR = new Git.Author("Sam Baker", "sam-officeassistant@officefloor");

	@TempDir
	Path folder;

	@Test
	public void takesAllFromARevisionWithoutRemovingWhatItKeeps() throws Exception {
		Git git = new Git(this.folder);
		git.init();
		Files.writeString(this.folder.resolve("pom.xml"), "<project/>\n");
		Files.writeString(this.folder.resolve("only-here.txt"), "here\n");
		Files.writeString(this.folder.resolve("changed.txt"), "before\n");
		Files.writeString(this.folder.resolve(".gitignore"), "target/\n");
		git.commitAll("Start", AUTHOR);
		git.startBranch("release", "main");
		Files.delete(this.folder.resolve("only-here.txt"));
		Files.writeString(this.folder.resolve("changed.txt"), "after\n");
		Files.writeString(this.folder.resolve("only-there.txt"), "there\n");
		git.commitAll("Released", AUTHOR);
		git.switchTo("main");

		Files.createDirectories(this.folder.resolve("target"));
		Files.writeString(this.folder.resolve("target/built.txt"), "built\n");
		Files.writeString(this.folder.resolve("untracked.txt"), "untracked\n");
		Object pom = Files.readAttributes(this.folder.resolve("pom.xml"), BasicFileAttributes.class).fileKey();

		git.takeAllFrom("release");

		assertEquals("main", git.branch(), "The branch worked on stays the same");
		assertEquals(pom, Files.readAttributes(this.folder.resolve("pom.xml"), BasicFileAttributes.class).fileKey(),
				"Never removed, so the project is never seen without it");
		assertEquals("after\n", Files.readString(this.folder.resolve("changed.txt")));
		assertEquals("there\n", Files.readString(this.folder.resolve("only-there.txt")));
		assertFalse(Files.exists(this.folder.resolve("only-here.txt")), "Not in the revision");
		assertFalse(Files.exists(this.folder.resolve("untracked.txt")), "Not followed by Git");
		assertTrue(Files.exists(this.folder.resolve("target/built.txt")), "Ignored, so kept");
		git.commitAll("Taken", AUTHOR);
		assertTrue(git.changedBetween("release", "HEAD").isEmpty(), "Every file as it is in the revision");
	}

}
