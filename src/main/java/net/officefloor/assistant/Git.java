package net.officefloor.assistant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 * Runs Git in a project, with Git's own command line, as OfficeAssistant keeps
 * each change on a branch of its own.
 * <p>
 * The computer's own Git settings are ignored, so a signing key or a hook there
 * never gets in the way, and every project behaves the same.
 *
 * @author Daniel Sagenschneider
 */
public class Git {

	/**
	 * Branch the released code is on.
	 */
	public static final String MAIN = "main";

	/**
	 * Longest a Git command may take.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(60);

	/**
	 * Most output kept from a command.
	 */
	private static final int MAX_OUTPUT = 1024 * 1024;

	/**
	 * Git could not do what was asked. Holds no output, as it may hold the
	 * person's details.
	 */
	public static class GitException extends Exception {

		private static final long serialVersionUID = 1L;

		/**
		 * Instantiate.
		 *
		 * @param command What was asked of Git, such as <code>commit</code>.
		 */
		public GitException(String command) {
			super("Git could not " + command);
		}
	}

	/**
	 * Who a commit is made by.
	 *
	 * @param name  Name.
	 * @param email Email.
	 */
	public record Author(String name, String email) {
	}

	/**
	 * Folder of the project.
	 */
	private final Path folder;

	/**
	 * Instantiate.
	 *
	 * @param folder Folder of the project.
	 */
	public Git(Path folder) {
		this.folder = folder;
	}

	/**
	 * Determines whether the project is a Git repository.
	 *
	 * @return <code>true</code> if it is.
	 */
	public boolean isRepository() {
		return this.folder.resolve(".git").toFile().exists();
	}

	/**
	 * Makes the project a repository, on {@link #MAIN}.
	 *
	 * @throws GitException If fails.
	 */
	public void init() throws GitException {
		this.run("init", "init", "--initial-branch=" + MAIN, "--quiet");
	}

	/**
	 * Commits everything in the project, as Git ignores what the project's
	 * <code>.gitignore</code> says.
	 *
	 * @param message Message of the commit.
	 * @param author  {@link Author}.
	 * @throws GitException If fails.
	 */
	public void commitAll(String message, Author author) throws GitException {
		this.run("add", "add", "--all");
		this.run("commit", Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL", author.email(),
				"GIT_COMMITTER_NAME", author.name(), "GIT_COMMITTER_EMAIL", author.email()), "commit", "--quiet",
				"--allow-empty", "--message", message);
	}

	/**
	 * Obtains the branch the project is on.
	 *
	 * @return Branch, or <code>null</code> if not on one.
	 * @throws GitException If fails.
	 */
	public String branch() throws GitException {
		String branch = this.run("read the branch", "symbolic-ref", "--quiet", "--short", "HEAD").strip();
		return branch.isEmpty() ? null : branch;
	}

	/**
	 * Starts a branch from another, and works on it.
	 *
	 * @param branch New branch.
	 * @param from   Branch it starts from.
	 * @throws GitException If fails.
	 */
	public void startBranch(String branch, String from) throws GitException {
		this.run("start a branch", "switch", "--quiet", "--create", branch, from);
	}

	/**
	 * Lists the folders in a folder of a branch.
	 *
	 * @param branch Branch.
	 * @param path   Folder in the project, such as <code>changes</code>.
	 * @return Names of the folders in it, or none if it is not on the branch.
	 * @throws GitException If fails.
	 */
	public List<String> folders(String branch, String path) throws GitException {
		String output = this.run("list " + path, "ls-tree", "-d", "--name-only", branch + ":" + path);
		List<String> folders = new ArrayList<>();
		for (String line : output.split("\\R")) {
			if (!line.isBlank()) {
				folders.add(line.strip());
			}
		}
		return folders;
	}

	/**
	 * Obtains what is committed at the top of the project, leaving out a folder,
	 * so two commits with the same files there give the same.
	 *
	 * @param excluded Folder left out, such as <code>changes</code>.
	 * @return Each entry with its object, or <code>null</code> when nothing is
	 *         committed.
	 */
	public String tree(String excluded) {
		try {
			StringBuilder tree = new StringBuilder();
			for (String line : this.run("list the project", "ls-tree", "HEAD").split("\\R")) {
				if (!line.isBlank() && !line.endsWith("\t" + excluded)) {
					tree.append(line.strip()).append('\n');
				}
			}
			return tree.toString();
		} catch (GitException ex) {
			return null;
		}
	}

	/**
	 * Determines whether a branch has a path, without changing what is on disk.
	 *
	 * @param branch Branch.
	 * @param path   Path in the project.
	 * @return <code>true</code> if it has.
	 */
	public boolean has(String branch, String path) {
		try {
			this.run("find " + path, "cat-file", "-e", branch + ":" + path);
			return true;
		} catch (GitException ex) {
			return false;
		}
	}

	/**
	 * Runs Git.
	 */
	private String run(String doing, String... arguments) throws GitException {
		return this.run(doing, Map.of(), arguments);
	}

	/**
	 * Runs Git, with further environment variables.
	 */
	private String run(String doing, Map<String, String> environment, String... arguments) throws GitException {
		List<String> command = new ArrayList<>();
		command.add("git");
		// The project may be owned by another user, as on a shared folder
		command.add("-c");
		command.add("safe.directory=*");
		command.addAll(List.of(arguments));
		ProcessBuilder builder = new ProcessBuilder(command).directory(this.folder.toFile())
				.redirectErrorStream(true);
		Map<String, String> env = builder.environment();
		// Only the project's own settings
		env.put("GIT_CONFIG_GLOBAL", "/dev/null");
		env.put("GIT_CONFIG_NOSYSTEM", "1");
		env.put("GIT_TERMINAL_PROMPT", "0");
		env.putAll(environment);
		try {
			Process process = builder.start();
			process.getOutputStream().close();
			byte[] output = read(process.getInputStream());
			if (!process.waitFor(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
				process.destroyForcibly();
				throw new GitException(doing);
			}
			if (process.exitValue() != 0) {
				throw new GitException(doing);
			}
			return new String(output, StandardCharsets.UTF_8);
		} catch (IOException ex) {
			throw new GitException(doing);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new GitException(doing);
		}
	}

	private static byte[] read(InputStream input) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		byte[] buffer = new byte[8192];
		int size;
		while ((size = input.read(buffer)) >= 0) {
			if (output.size() < MAX_OUTPUT) {
				output.write(buffer, 0, Math.min(size, MAX_OUTPUT - output.size()));
			}
		}
		return output.toByteArray();
	}

}
