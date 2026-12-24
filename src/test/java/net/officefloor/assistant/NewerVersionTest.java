package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests finding whether a newer OfficeAssistant is out, from the signed
 * configuration OfficeBootstrap started it from.
 *
 * @author Daniel Sagenschneider
 */
public class NewerVersionTest {

	private static final String IMAGE = "ghcr.io/officefloor/officeassistant:0.1.0";

	@TempDir
	Path folder;

	private KeyPair keys;

	private String key;

	private Path configuration;

	@BeforeEach
	public void keys() throws Exception {
		this.keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
		this.key = Base64.getEncoder().encodeToString(this.keys.getPublic().getEncoded());
		this.configuration = this.folder.resolve("configuration.json");
	}

	@Test
	public void currentWhileTheConfigurationPinsThisImage() throws Exception {
		this.signed(pinning(IMAGE));
		assertEquals(NewerVersion.CURRENT, this.check(IMAGE));
	}

	@Test
	public void newerOnceTheConfigurationPinsAnotherVersion() throws Exception {
		this.signed(pinning("ghcr.io/officefloor/officeassistant:0.1.1"));
		assertEquals(NewerVersion.NEWER, this.check(IMAGE));
	}

	@Test
	public void newerOnceTheConfigurationPinsADigest() throws Exception {
		this.signed(pinning("ghcr.io/officefloor/officeassistant@sha256:abc"));
		assertEquals(NewerVersion.NEWER, this.check(IMAGE));
	}

	@Test
	public void newerOnceOnlyANewerOfficeBootstrapIsFollowed() throws Exception {
		this.signed("upgrade\n");
		assertEquals(NewerVersion.NEWER, this.check(IMAGE));
	}

	@Test
	public void notKnownUnlessSignedByTheKey() throws Exception {
		Files.writeString(this.configuration, pinning("ghcr.io/officefloor/officeassistant:0.1.1"));
		KeyPair other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
		Files.writeString(this.signature(), sign(other, Files.readString(this.configuration)));
		assertEquals(NewerVersion.NOT_KNOWN, this.check(IMAGE));
	}

	@Test
	public void notKnownWithoutItsSignature() throws Exception {
		Files.writeString(this.configuration, pinning("ghcr.io/officefloor/officeassistant:0.1.1"));
		assertEquals(NewerVersion.NOT_KNOWN, this.check(IMAGE));
	}

	@Test
	public void notKnownWhenNotPinned() throws Exception {
		this.signed(pinning("ghcr.io/officefloor/other:0.1.1"));
		assertEquals(NewerVersion.NOT_KNOWN, this.check(IMAGE));
	}

	@Test
	public void notKnownWhenNotGiven() throws Exception {
		this.signed(pinning(IMAGE));
		assertEquals(NewerVersion.NOT_KNOWN, new NewerVersion(null, this.key, IMAGE).check());
		assertEquals(NewerVersion.NOT_KNOWN, new NewerVersion(this.configuration.toString(), "", IMAGE).check());
		assertEquals(NewerVersion.NOT_KNOWN, new NewerVersion(this.configuration.toString(), this.key, null).check());
	}

	@Test
	public void repositoryOfAnImage() {
		assertEquals("ghcr.io/officefloor/officeassistant", NewerVersion.repository(IMAGE));
		assertEquals("officeassistant", NewerVersion.repository("officeassistant:local"));
		assertEquals("localhost:5000/officeassistant", NewerVersion.repository("localhost:5000/officeassistant"));
		assertEquals("ghcr.io/a/b", NewerVersion.repository("ghcr.io/a/b@sha256:abc"));
	}

	private String check(String image) {
		return new NewerVersion(this.configuration.toString(), this.key, image).check();
	}

	private static String pinning(String image) {
		return "{ \"version\": 1, \"containers\": [ { \"id\": \"ai\", \"image\": \"ghcr.io/officefloor/ai:1.0.0\" },"
				+ " { \"id\": \"officeassistant\", \"image\": \"" + image + "\" } ] }";
	}

	private void signed(String text) throws Exception {
		Files.writeString(this.configuration, text, StandardCharsets.UTF_8);
		Files.writeString(this.signature(), sign(this.keys, text));
	}

	private Path signature() {
		return this.configuration.resolveSibling("configuration.json.sig");
	}

	private static String sign(KeyPair keys, String text) throws Exception {
		Signature signature = Signature.getInstance("Ed25519");
		signature.initSign(keys.getPrivate());
		signature.update(text.getBytes(StandardCharsets.UTF_8));
		return Base64.getEncoder().encodeToString(signature.sign());
	}

}
