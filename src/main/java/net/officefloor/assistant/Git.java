package net.officefloor.assistant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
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
	 * Obtains the folder of the project.
	 *
	 * @return Folder of the project.
	 */
	public Path folder() {
		return this.folder;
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
	 * Commits only one file, as it is in the project, onto the branch the
	 * project is on, leaving anything else not yet committed as it is.
	 *
	 * @param path    Path of the file, relative to the project.
	 * @param message Message of the commit.
	 * @param author  {@link Author}.
	 * @throws GitException If fails.
	 */
	public void commitFile(String path, String message, Author author) throws GitException {
		this.run("add " + path, "add", "--", path);
		this.run("commit " + path, Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL", author.email(),
				"GIT_COMMITTER_NAME", author.name(), "GIT_COMMITTER_EMAIL", author.email()), "commit", "--quiet",
				"--only", "--message", message, "--", path);
	}

	/**
	 * Reads a file as it is on a branch.
	 *
	 * @param branch Branch, such as {@link #MAIN}.
	 * @param path   Path of the file, relative to the project.
	 * @return Content, or <code>null</code> if the branch has no such file.
	 */
	public String read(String branch, String path) {
		if (!this.has(branch, path)) {
			return null;
		}
		try {
			return this.run("read " + path, "show", branch + ":" + path);
		} catch (GitException ex) {
			return null;
		}
	}

	/**
	 * Commits a file onto another branch, as it is in the project, without
	 * leaving the branch the project is on, so what is being worked on is left
	 * as it is.
	 *
	 * @param branch  Branch to commit onto, such as {@link #MAIN}.
	 * @param path    Path of the file, relative to the project.
	 * @param message Message of the commit.
	 * @param author  {@link Author}.
	 * @throws GitException If fails.
	 */
	public void commitOnto(String branch, String path, String message, Author author) throws GitException {
		this.commitOnto(branch, path, this.folder.resolve(path), message, author);
	}

	/**
	 * Commits a file onto another branch, with the content of a file anywhere,
	 * without leaving the branch the project is on, so what is being worked on
	 * is left as it is, and the project's own file too.
	 *
	 * @param branch  Branch to commit onto, such as {@link #MAIN}.
	 * @param path    Path of the file in the branch, relative to the project.
	 * @param content File holding its content.
	 * @param message Message of the commit.
	 * @param author  {@link Author}.
	 * @throws GitException If fails.
	 */
	public void commitOnto(String branch, String path, Path content, String message, Author author)
			throws GitException {
		Path index = null;
		try {
			index = Files.createTempFile("officeassistant-index", null);
			Files.delete(index); // Git makes it
			Map<String, String> separate = Map.of("GIT_INDEX_FILE", index.toString());
			this.run("read " + branch, separate, "read-tree", branch);
			String blob = this.run("keep " + path, "hash-object", "-w", "--", content.toAbsolutePath().toString())
					.strip();
			this.run("stage " + path, separate, "update-index", "--add", "--cacheinfo", "100644," + blob + "," + path);
			String tree = this.run("write the tree", separate, "write-tree").strip();
			String parent = this.commit(branch);
			String commit = this.run("commit onto " + branch,
					Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL", author.email(), "GIT_COMMITTER_NAME",
							author.name(), "GIT_COMMITTER_EMAIL", author.email()),
					"commit-tree", tree, "-p", parent, "-m", message).strip();
			this.run("move " + branch, "update-ref", "refs/heads/" + branch, commit, parent);
		} catch (IOException ex) {
			throw new GitException("commit onto " + branch);
		} finally {
			if (index != null) {
				try {
					Files.deleteIfExists(index);
				} catch (IOException ex) {
					// Only a temporary file
				}
			}
		}
	}

	/**
	 * Removes files from the branch the project is on, and from the project,
	 * committing only their removal, leaving anything else not yet committed as
	 * it is.
	 *
	 * @param paths   Paths of the files, relative to the project.
	 * @param message Message of the commit.
	 * @param author  {@link Author}.
	 * @throws GitException If fails.
	 */
	public void removeFiles(List<String> paths, String message, Author author) throws GitException {
		List<String> remove = new ArrayList<>(List.of("rm", "--quiet", "--"));
		remove.addAll(paths);
		this.run("remove " + paths, remove.toArray(String[]::new));
		List<String> commit = new ArrayList<>(List.of("commit", "--quiet", "--message", message, "--"));
		commit.addAll(paths);
		this.run("commit removing " + paths, Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL",
				author.email(), "GIT_COMMITTER_NAME", author.name(), "GIT_COMMITTER_EMAIL", author.email()),
				commit.toArray(String[]::new));
	}

	/**
	 * Removes files from another branch, without leaving the branch the project
	 * is on, so what is being worked on is left as it is.
	 *
	 * @param branch  Branch to remove from, such as {@link #MAIN}.
	 * @param paths   Paths of the files in the branch, relative to the project.
	 * @param message Message of the commit.
	 * @param author  {@link Author}.
	 * @throws GitException If fails.
	 */
	public void removeOnto(String branch, List<String> paths, String message, Author author) throws GitException {
		Path index = null;
		try {
			index = Files.createTempFile("officeassistant-index", null);
			Files.delete(index); // Git makes it
			Map<String, String> separate = Map.of("GIT_INDEX_FILE", index.toString());
			this.run("read " + branch, separate, "read-tree", branch);
			for (String path : paths) {
				this.run("unstage " + path, separate, "update-index", "--force-remove", "--", path);
			}
			String tree = this.run("write the tree", separate, "write-tree").strip();
			String parent = this.commit(branch);
			String commit = this.run("commit onto " + branch,
					Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL", author.email(), "GIT_COMMITTER_NAME",
							author.name(), "GIT_COMMITTER_EMAIL", author.email()),
					"commit-tree", tree, "-p", parent, "-m", message).strip();
			this.run("move " + branch, "update-ref", "refs/heads/" + branch, commit, parent);
		} catch (IOException ex) {
			throw new GitException("remove from " + branch);
		} finally {
			if (index != null) {
				try {
					Files.deleteIfExists(index);
				} catch (IOException ex) {
					// Only a temporary file
				}
			}
		}
	}

	/**
	 * Merges a branch into the branch the project is on.
	 *
	 * @param branch  Branch to merge.
	 * @param message Message of the merge.
	 * @param author  {@link Author}.
	 * @throws GitException If fails, such as on a conflict, leaving it as it was.
	 */
	public void merge(String branch, String message, Author author) throws GitException {
		Map<String, String> as = Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL", author.email(),
				"GIT_COMMITTER_NAME", author.name(), "GIT_COMMITTER_EMAIL", author.email());
		try {
			this.run("merge " + branch, as, "merge", "--quiet", "--no-ff", "--no-edit", "--message", message, branch);
		} catch (GitException ex) {
			try {
				this.run("abort the merge", "merge", "--abort");
			} catch (GitException ignored) {
				// Nothing to abort
			}
			throw ex;
		}
	}

	/**
	 * Merges a branch into the branch the project is on, leaving any conflict
	 * as Git marks it in the files, for the AI to join, and the merge open until
	 * its next commit. Merged cleanly, it is committed.
	 *
	 * @param branch  Branch to merge.
	 * @param message Message of the merge.
	 * @param author  {@link Author}.
	 * @return <code>true</code> if merged cleanly, <code>false</code> if left
	 *         open with conflicts.
	 * @throws GitException If fails other than by a conflict, leaving it as it
	 *                      was.
	 */
	public boolean mergeLeavingConflicts(String branch, String message, Author author) throws GitException {
		Map<String, String> as = Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL", author.email(),
				"GIT_COMMITTER_NAME", author.name(), "GIT_COMMITTER_EMAIL", author.email());
		try {
			this.run("merge " + branch, as, "merge", "--quiet", "--no-ff", "--no-edit", "--message", message, branch);
			return true;
		} catch (GitException ex) {
			if (this.isMerging() && !this.conflicted().isEmpty()) {
				return false;
			}
			try {
				this.run("abort the merge", "merge", "--abort");
			} catch (GitException ignored) {
				// Nothing to abort
			}
			throw ex;
		}
	}

	/**
	 * Indicates whether a merge is open, waiting for its commit.
	 *
	 * @return <code>true</code> if merging.
	 */
	public boolean isMerging() {
		try {
			this.run("check for a merge", "rev-parse", "--quiet", "--verify", "MERGE_HEAD");
			return true;
		} catch (GitException ex) {
			return false;
		}
	}

	/**
	 * Lists the files a merge left in conflict, until they are added.
	 *
	 * @return Paths, relative to the project.
	 * @throws GitException If fails.
	 */
	public List<String> conflicted() throws GitException {
		List<String> paths = new ArrayList<>();
		for (String line : this.run("list the conflicts", "diff", "--name-only", "--diff-filter=U").split("\\R")) {
			if (!line.isBlank()) {
				paths.add(line.strip());
			}
		}
		return paths;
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
	 * Lists the files in a folder of a branch, not those in folders within it.
	 *
	 * @param branch Branch.
	 * @param path   Folder in the project, such as <code>seed/store</code>.
	 * @return Names of the files in it.
	 * @throws GitException If fails, such as the folder not being on the
	 *                      branch.
	 */
	public List<String> files(String branch, String path) throws GitException {
		String output = this.run("list " + path, "ls-tree", branch + ":" + path);
		List<String> files = new ArrayList<>();
		for (String line : output.split("\\R")) {
			// Each line is its mode, type and object, then a tab and its name
			int tab = line.indexOf('\t');
			if ((tab > 0) && line.substring(0, tab).contains(" blob ")) {
				files.add(line.substring(tab + 1).strip());
			}
		}
		return files;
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
	 * Obtains the commit a branch is at.
	 *
	 * @param revision Branch, or another revision, such as <code>HEAD</code>.
	 * @return Commit.
	 * @throws GitException If fails, as when there is no such branch.
	 */
	public String commit(String revision) throws GitException {
		return this.run("find " + revision, "rev-parse", "--verify", "--quiet", revision + "^{commit}").strip();
	}

	/**
	 * Determines whether a branch exists.
	 *
	 * @param branch Branch.
	 * @return <code>true</code> if it does.
	 */
	public boolean hasBranch(String branch) {
		try {
			this.commit("refs/heads/" + branch);
			return true;
		} catch (GitException ex) {
			return false;
		}
	}

	/**
	 * Obtains the commit two revisions last had in common, such as where a
	 * change left {@link #MAIN}.
	 *
	 * @param first  Revision.
	 * @param second Revision.
	 * @return Commit.
	 * @throws GitException If fails.
	 */
	public String mergeBase(String first, String second) throws GitException {
		return this.run("find where " + second + " started", "merge-base", first, second).strip();
	}

	/**
	 * Determines whether a revision holds another, as when a branch already
	 * has what was merged into it.
	 *
	 * @param revision Revision that may be held.
	 * @param holder   Revision that may hold it.
	 * @return <code>true</code> if it holds it.
	 */
	public boolean holds(String revision, String holder) {
		try {
			this.run("check " + holder + " holds " + revision, "merge-base", "--is-ancestor", revision, holder);
			return true;
		} catch (GitException ex) {
			return false;
		}
	}

	/**
	 * Determines whether a revision was merged into a branch, as a merge's
	 * second parent, such as a release branch merged into {@link #MAIN}.
	 *
	 * @param revision Revision.
	 * @param branch   Branch.
	 * @return <code>true</code> if merged into it.
	 */
	public boolean isMergedInto(String revision, String branch) {
		try {
			String commit = this.commit(revision);
			for (String line : this.run("read the merges of " + branch, "rev-list", "--merges", "--parents",
					"--max-count=50", branch).split("\n")) {
				String[] commits = line.strip().split(" ");
				for (int i = 2; i < commits.length; i++) {
					if (commit.equals(commits[i])) {
						return true;
					}
				}
			}
			return false;
		} catch (GitException ex) {
			return false;
		}
	}

	/**
	 * Moves a branch not worked on forward to a revision holding it, as when the
	 * code kept elsewhere has moved on.
	 *
	 * @param branch   Branch.
	 * @param revision Revision.
	 * @throws GitException If fails, as when it does not hold the branch.
	 */
	public void forward(String branch, String revision) throws GitException {
		if (!this.holds(branch, revision)) {
			throw new GitException("move " + branch + " forward to " + revision + ", as it does not hold it");
		}
		this.run("move " + branch + " forward", "update-ref", "refs/heads/" + branch, this.commit(revision),
				this.commit(branch));
	}

	/**
	 * Makes a branch, replacing any of that name, of one commit on another
	 * that changes nothing, only the message, without leaving the branch worked
	 * on.
	 *
	 * @param branch  Branch, not the one worked on.
	 * @param from    Revision it starts from.
	 * @param message Message.
	 * @param author  {@link Author}.
	 * @throws GitException If fails.
	 */
	public void makeBranch(String branch, String from, String message, Author author) throws GitException {
		String base = this.commit(from);
		String commit = this.run("commit", Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL",
				author.email(), "GIT_COMMITTER_NAME", author.name(), "GIT_COMMITTER_EMAIL", author.email()),
				"commit-tree", base + "^{tree}", "-p", base, "-m", message).strip();
		this.run("make " + branch, "update-ref", "refs/heads/" + branch, commit);
	}

	/**
	 * Commits nothing, only the message, such as to name what a new branch is
	 * for.
	 *
	 * @param message Message.
	 * @param author  {@link Author}.
	 * @throws GitException If fails.
	 */
	public void commitEmpty(String message, Author author) throws GitException {
		this.run("commit", Map.of("GIT_AUTHOR_NAME", author.name(), "GIT_AUTHOR_EMAIL", author.email(),
				"GIT_COMMITTER_NAME", author.name(), "GIT_COMMITTER_EMAIL", author.email()), "commit", "--quiet",
				"--allow-empty", "--message", message);
	}

	/**
	 * Works on another branch, throwing away what is not committed in the files
	 * Git follows.
	 *
	 * @param branch Branch.
	 * @throws GitException If fails.
	 */
	public void switchTo(String branch) throws GitException {
		this.run("switch to " + branch, "switch", "--quiet", "--discard-changes", branch);
	}

	/**
	 * Deletes a branch, which must not be the one worked on.
	 *
	 * @param branch Branch.
	 * @throws GitException If fails.
	 */
	public void deleteBranch(String branch) throws GitException {
		this.run("delete " + branch, "branch", "--quiet", "-D", branch);
	}

	/**
	 * Moves the branch worked on to a commit, with its files as they were then,
	 * and removes files Git does not follow, apart from those it ignores.
	 *
	 * @param revision Revision, such as <code>HEAD~1</code>.
	 * @throws GitException If fails.
	 */
	public void resetTo(String revision) throws GitException {
		this.run("reset", "reset", "--quiet", "--hard", revision);
		this.run("clean", "clean", "-d", "--force", "--quiet");
	}

	/**
	 * Determines whether anything is not committed, apart from what Git ignores.
	 *
	 * @return <code>true</code> when everything is committed.
	 * @throws GitException If fails.
	 */
	public boolean isClean() throws GitException {
		return this.run("read the status", "status", "--porcelain").isBlank();
	}

	/**
	 * Lists the files of a folder that differ from a revision, counting what is
	 * not yet committed, apart from what Git ignores.
	 *
	 * @param revision  Revision compared with.
	 * @param path      Folder in the project, such as <code>tests</code>.
	 * @param withAdded Whether files added count, or only those changed or
	 *                  removed.
	 * @return Paths of the files.
	 * @throws GitException If fails.
	 */
	public List<String> changed(String revision, String path, boolean withAdded) throws GitException {
		this.run("add", "add", "--all");
		List<String> command = new ArrayList<>(List.of("diff", "--cached", "--name-only", "--no-renames"));
		if (!withAdded) {
			command.add("--diff-filter=a");
		}
		command.addAll(List.of(revision, "--", path));
		List<String> files = new ArrayList<>();
		for (String line : this.run("compare " + path, command.toArray(String[]::new)).split("\\R")) {
			if (!line.isBlank()) {
				files.add(line.strip());
			}
		}
		return files;
	}

	/**
	 * Counts the lines added and removed since a revision, counting what is not
	 * yet committed, apart from what Git ignores. A file Git sees as binary has
	 * no lines.
	 *
	 * @param revision Revision compared with.
	 * @param excluded Paths left out, as Git's pathspecs, such as
	 *                 <code>tests</code> or
	 *                 <code>:(glob)**&#47;pnpm-lock.yaml</code>.
	 * @return Lines added and removed.
	 * @throws GitException If fails.
	 */
	public long linesChanged(String revision, String... excluded) throws GitException {
		this.run("add", "add", "--all");
		List<String> command = new ArrayList<>(
				List.of("diff", "--cached", "--numstat", "--no-renames", revision, "--", "."));
		for (String path : excluded) {
			command.add(path.startsWith(":(") ? ":(exclude," + path.substring(2) : ":(exclude)" + path);
		}
		return lines(this.run("count the lines changed", command.toArray(String[]::new)));
	}

	/**
	 * Counts the lines added and removed between two commits, as committed, so
	 * nothing being worked on is touched.
	 *
	 * @param from     Revision before.
	 * @param to       Revision after.
	 * @param excluded Paths left out, as for {@link #linesChanged(String, String...)}.
	 * @return Lines added and removed.
	 * @throws GitException If fails.
	 */
	public long linesBetween(String from, String to, String... excluded) throws GitException {
		List<String> command = new ArrayList<>(List.of("diff", "--numstat", "--no-renames", from, to, "--", "."));
		for (String path : excluded) {
			command.add(path.startsWith(":(") ? ":(exclude," + path.substring(2) : ":(exclude)" + path);
		}
		return lines(this.run("count the lines changed", command.toArray(String[]::new)));
	}

	/**
	 * Lists the files changed between two commits, as committed, so nothing
	 * being worked on is touched.
	 *
	 * @param from Revision before.
	 * @param to   Revision after.
	 * @return Paths of the files.
	 * @throws GitException If fails.
	 */
	public List<String> changedBetween(String from, String to) throws GitException {
		List<String> files = new ArrayList<>();
		for (String line : this.run("compare", "diff", "--name-only", "--no-renames", from, to).split("\\R")) {
			if (!line.isBlank()) {
				files.add(line.strip());
			}
		}
		return files;
	}

	/**
	 * Adds up Git's counts of the lines each file adds and removes. A file Git
	 * sees as binary has no lines.
	 */
	private static long lines(String numstat) {
		long lines = 0;
		for (String line : numstat.split("\\R")) {
			String[] counts = line.split("\t", 3);
			if ((counts.length == 3) && counts[0].matches("\\d+") && counts[1].matches("\\d+")) {
				lines += Long.parseLong(counts[0]) + Long.parseLong(counts[1]);
			}
		}
		return lines;
	}

	/**
	 * Writes what changed between two revisions, as one diff, leaving out
	 * paths.
	 *
	 * @param file     File written.
	 * @param from     Revision before.
	 * @param to       Revision after.
	 * @param excluded Paths left out, as Git's pathspecs, such as
	 *                 <code>tests</code> or
	 *                 <code>:(glob)**&#47;pnpm-lock.yaml</code>.
	 * @throws GitException If fails.
	 */
	public void diff(Path file, String from, String to, String... excluded) throws GitException {
		List<String> command = new ArrayList<>(
				List.of("diff", "--no-color", "--output=" + file.toAbsolutePath(), from, to, "--", "."));
		for (String path : excluded) {
			command.add(path.startsWith(":(") ? ":(exclude," + path.substring(2) : ":(exclude)" + path);
		}
		this.run("write the diff", command.toArray(String[]::new));
	}

	/**
	 * Makes paths as they are on another branch, removing what that branch does
	 * not have.
	 *
	 * @param branch Branch.
	 * @param paths  Paths in the project.
	 * @throws GitException If fails.
	 */
	public void takeFrom(String branch, String... paths) throws GitException {
		List<String> remove = new ArrayList<>(List.of("rm", "-r", "-q", "--force", "--ignore-unmatch", "--"));
		remove.addAll(List.of(paths));
		this.run("remove what is taken", remove.toArray(String[]::new));
		List<String> clean = new ArrayList<>(List.of("clean", "-d", "--force", "--quiet", "--"));
		clean.addAll(List.of(paths));
		this.run("clean what is taken", clean.toArray(String[]::new));
		List<String> found = new ArrayList<>();
		for (String path : paths) {
			if (this.has(branch, path)) {
				found.add(path);
			}
		}
		if (!found.isEmpty()) {
			List<String> take = new ArrayList<>(List.of("checkout", branch, "--"));
			take.addAll(found);
			this.run("take from " + branch, take.toArray(String[]::new));
		}
	}

	/**
	 * Makes every file as it is at a revision, removing what it does not have,
	 * apart from what Git ignores. The branch worked on stays the same.
	 *
	 * @param revision Revision, such as a branch.
	 * @throws GitException If fails.
	 */
	public void takeAllFrom(String revision) throws GitException {
		this.run("remove what is taken", "rm", "-r", "-q", "--force", "--ignore-unmatch", "--", ".");
		this.run("clean what is taken", "clean", "-d", "--force", "--quiet", "--", ".");
		this.run("take from " + revision, "checkout", revision, "--", ".");
	}

	/**
	 * Lists the values of a trailer in the messages of commits.
	 *
	 * @param trailer Trailer, such as <code>Release-Stage</code>.
	 * @param range   Commits, such as <code>main..HEAD</code>, or
	 *                <code>-1</code> with a revision for only that commit.
	 * @return Values, newest first.
	 * @throws GitException If fails.
	 */
	public List<String> trailers(String trailer, String... range) throws GitException {
		List<String> command = new ArrayList<>(
				List.of("log", "--format=%(trailers:key=" + trailer + ",valueonly,separator=%x2C)"));
		command.addAll(List.of(range));
		List<String> values = new ArrayList<>();
		for (String line : this.run("read the trailers", command.toArray(String[]::new)).split("\\R")) {
			for (String value : line.split(",")) {
				if (!value.isBlank()) {
					values.add(value.strip());
				}
			}
		}
		return values;
	}

	/**
	 * Finds the newest, or oldest, commit with a trailer holding one of the
	 * values.
	 *
	 * @param trailer  Trailer, such as <code>Release-Stage</code>.
	 * @param values   Values, any of which is found.
	 * @param isNewest Whether the newest is found, else the oldest.
	 * @param range    Commits, such as <code>main..HEAD</code>.
	 * @return Commit, or <code>null</code> when none has it.
	 * @throws GitException If fails.
	 */
	public String commitWith(String trailer, Collection<String> values, boolean isNewest, String range)
			throws GitException {
		List<String> command = new ArrayList<>(
				List.of("log", "--format=%H%x09%(trailers:key=" + trailer + ",valueonly,separator=%x2C)"));
		if (!isNewest) {
			command.add("--reverse");
		}
		command.add(range);
		String log = this.run("find the trailers", command.toArray(String[]::new));
		for (String line : log.split("\\R")) {
			String[] parts = line.split("\t", 2);
			if (parts.length == 2) {
				for (String value : parts[1].split(",")) {
					if (values.contains(value.strip())) {
						return parts[0].strip();
					}
				}
			}
		}
		return null;
	}

	/**
	 * Has Git ignore a path in this project only, without changing its
	 * <code>.gitignore</code>.
	 *
	 * @param pattern Pattern, such as <code>.release/</code>.
	 * @throws GitException If fails.
	 */
	public void ignore(String pattern) throws GitException {
		Path exclude = this.folder.resolve(".git").resolve("info").resolve("exclude");
		try {
			String current = Files.isRegularFile(exclude)
					? Files.readString(exclude, StandardCharsets.UTF_8)
					: "";
			if (current.lines().noneMatch(pattern::equals)) {
				Files.createDirectories(exclude.getParent());
				Files.writeString(exclude,
						current + ((current.isEmpty() || current.endsWith("\n")) ? "" : "\n") + pattern + "\n",
						StandardCharsets.UTF_8);
			}
		} catch (IOException ex) {
			throw new GitException("ignore " + pattern);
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
