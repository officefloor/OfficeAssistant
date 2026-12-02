package net.officefloor.assistant;

/**
 * Status of OfficeAssistant, shown on the welcome page.
 *
 * @author Daniel Sagenschneider
 */
public class Status {

	/**
	 * A folder OfficeAssistant keeps things in.
	 */
	public static class Folder {

		/**
		 * Path of the folder, inside the container.
		 */
		public final String path;

		/**
		 * Whether OfficeAssistant can write to it.
		 */
		public final boolean writable;

		/**
		 * Instantiate.
		 *
		 * @param path     Path of the folder, inside the container.
		 * @param writable Whether OfficeAssistant can write to it.
		 */
		public Folder(String path, boolean writable) {
			this.path = path;
			this.writable = writable;
		}
	}

	/**
	 * Version of OfficeAssistant.
	 */
	public final String version;

	/**
	 * Version of Java running it.
	 */
	public final String java;

	/**
	 * Home folder, holding settings.
	 */
	public final Folder home;

	/**
	 * Work folder, holding the code of the person's applications.
	 */
	public final Folder work;

	/**
	 * Instantiate.
	 *
	 * @param version Version of OfficeAssistant.
	 * @param java    Version of Java running it.
	 * @param home    Home folder, holding settings.
	 * @param work    Work folder, holding the code of the person's applications.
	 */
	public Status(String version, String java, Folder home, Folder work) {
		this.version = version;
		this.java = java;
		this.home = home;
		this.work = work;
	}

}
