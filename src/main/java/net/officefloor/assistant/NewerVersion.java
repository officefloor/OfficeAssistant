package net.officefloor.assistant;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * <p>
 * Finds whether a newer OfficeAssistant is out, for when OfficeAssistant itself
 * fails, as only a newer one can mend it.
 * <p>
 * It reads the configuration OfficeBootstrap started it from, again, as
 * OfficeBootstrap gives its address and key, checking it is signed by that key,
 * then compares the image it pins with this one's own. Nothing identifying is
 * sent, as reading it is only the request OfficeBootstrap makes as it starts.
 * Starting OfficeAssistant again, as the first time, then replaces the
 * container with the newer image.
 *
 * @author Daniel Sagenschneider
 */
public class NewerVersion {

	/**
	 * Environment variable with where the configuration is: an address over
	 * HTTPS, or a file, with its signature beside it.
	 */
	public static final String CONFIGURATION = "OFFICEASSISTANT_CONFIGURATION";

	/**
	 * Environment variable with the configuration's key: the Base64 of its
	 * Ed25519 public key, as OfficeBootstrap holds it.
	 */
	public static final String KEY = "OFFICEASSISTANT_CONFIGURATION_KEY";

	/**
	 * Environment variable with this OfficeAssistant's own image.
	 */
	public static final String IMAGE = "OFFICEASSISTANT_IMAGE";

	/**
	 * A newer OfficeAssistant is out.
	 */
	public static final String NEWER = "newer";

	/**
	 * This is the newest OfficeAssistant.
	 */
	public static final String CURRENT = "current";

	/**
	 * Whether a newer OfficeAssistant is out could not be found.
	 */
	public static final String NOT_KNOWN = "not_known";

	/**
	 * Whole text of a configuration asking for a newer OfficeBootstrap, which
	 * only a newer OfficeAssistant follows.
	 */
	private static final String UPGRADE = "upgrade";

	/**
	 * Longest to wait for the configuration.
	 */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	/**
	 * Largest configuration read.
	 */
	private static final int MAX_SIZE = 1024 * 1024;

	/**
	 * {@link JsonMapper}.
	 */
	private static final JsonMapper mapper = JsonMapper.builder().build();

	/**
	 * Obtains it, as OfficeBootstrap gave the configuration.
	 *
	 * @return {@link NewerVersion}, which answers {@link #NOT_KNOWN} when not
	 *         given.
	 */
	public static NewerVersion of() {
		return new NewerVersion(System.getenv(CONFIGURATION), System.getenv(KEY), System.getenv(IMAGE));
	}

	/**
	 * Where the configuration is, or <code>null</code>.
	 */
	private final String location;

	/**
	 * Base64 of the configuration's key, or <code>null</code>.
	 */
	private final String key;

	/**
	 * This OfficeAssistant's own image, or <code>null</code>.
	 */
	private final String image;

	/**
	 * Instantiate.
	 *
	 * @param location Where the configuration is: an address over HTTPS, or a
	 *                 file, or <code>null</code>.
	 * @param key      Base64 of the configuration's Ed25519 public key, or
	 *                 <code>null</code>.
	 * @param image    This OfficeAssistant's own image, or <code>null</code>.
	 */
	public NewerVersion(String location, String key, String image) {
		this.location = blank(location) ? null : location.strip();
		this.key = blank(key) ? null : key.strip();
		this.image = blank(image) ? null : image.strip();
	}

	/**
	 * Finds whether a newer OfficeAssistant is out.
	 *
	 * @return {@link #NEWER}, {@link #CURRENT} or {@link #NOT_KNOWN}.
	 */
	public String check() {
		if ((this.location == null) || (this.key == null) || (this.image == null)) {
			return NOT_KNOWN;
		}
		String text = this.read(this.location);
		String signature = this.read(this.location + ".sig");
		if ((text == null) || (signature == null) || !this.isSigned(text, signature)) {
			return NOT_KNOWN;
		}
		if (UPGRADE.equals(text.strip())) {
			// Only a newer OfficeBootstrap is followed, which starts a newer OfficeAssistant
			return NEWER;
		}
		try {
			String repository = repository(this.image);
			for (JsonNode container : mapper.readTree(text).path("containers")) {
				String pinned = container.path("image").asString("").strip();
				if (repository.equals(repository(pinned))) {
					return this.image.equals(pinned) ? CURRENT : NEWER;
				}
			}
			return NOT_KNOWN;
		} catch (RuntimeException ex) {
			return NOT_KNOWN;
		}
	}

	/**
	 * Checks the text is signed by the configuration's key.
	 */
	private boolean isSigned(String text, String signature) {
		try {
			PublicKey publicKey = KeyFactory.getInstance("Ed25519")
					.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(this.key)));
			Signature check = Signature.getInstance("Ed25519");
			check.initVerify(publicKey);
			check.update(text.getBytes(StandardCharsets.UTF_8));
			return check.verify(Base64.getDecoder().decode(signature.strip()));
		} catch (Exception ex) {
			return false;
		}
	}

	/**
	 * Obtains the repository of an image, without its tag or digest.
	 */
	static String repository(String image) {
		String name = image.contains("@") ? image.substring(0, image.indexOf('@')) : image;
		int tag = name.lastIndexOf(':');
		return (tag > name.lastIndexOf('/')) ? name.substring(0, tag) : name;
	}

	/**
	 * Reads a file of the configuration, from an address over HTTPS or a file.
	 */
	private String read(String where) {
		try {
			if (where.startsWith("https://")) {
				HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT)
						.followRedirects(HttpClient.Redirect.NORMAL).build();
				HttpResponse<byte[]> response = client.send(
						HttpRequest.newBuilder(URI.create(where)).timeout(TIMEOUT).GET().build(),
						HttpResponse.BodyHandlers.ofByteArray());
				if ((response.statusCode() != 200) || (response.body().length > MAX_SIZE)
						|| !response.uri().getScheme().equals("https")) {
					return null;
				}
				return new String(response.body(), StandardCharsets.UTF_8);
			} else if (!where.contains("://")) {
				Path file = Path.of(where);
				if (!Files.isRegularFile(file) || (Files.size(file) > MAX_SIZE)) {
					return null;
				}
				return Files.readString(file, StandardCharsets.UTF_8);
			}
			return null;
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		} catch (Exception ex) {
			return null;
		}
	}

	/**
	 * Whether a value is not given.
	 */
	private static boolean blank(String value) {
		return (value == null) || value.isBlank();
	}

}
