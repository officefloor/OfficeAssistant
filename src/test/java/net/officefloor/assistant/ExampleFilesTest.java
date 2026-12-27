package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.modelcontextprotocol.spec.McpSchema;
import net.officefloor.build.mcp.ComponentServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests {@link ExampleFiles}.
 *
 * @author Daniel Sagenschneider
 */
public class ExampleFilesTest {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private static final byte[] PNG = Base64.getDecoder().decode(
			"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

	private static final byte[] PDF = "%PDF-1.7\n%order form\n".getBytes(StandardCharsets.US_ASCII);

	private static final String CHANGE = "2026-12-18T01-00-00Z";

	@TempDir
	Path folder;

	private String prototyping = CHANGE;

	private ExampleFiles examples() {
		return new ExampleFiles(new ExampleFiles.Project() {

			@Override
			public Path folder() {
				return ExampleFilesTest.this.folder;
			}

			@Override
			public String prototyping() {
				return ExampleFilesTest.this.prototyping;
			}
		}, new Person("sam", "Sam Baker"), Clock.fixed(Instant.parse("2026-12-18T02:00:00Z"), ZoneOffset.UTC));
	}

	private static String status(McpSchema.CallToolResult result) {
		return String.valueOf(((Map<?, ?>) result.structuredContent()).get("status"));
	}

	private Path requirements() throws Exception {
		Path file = this.folder.resolve(Change.CHANGES).resolve(CHANGE).resolve(Change.REQUIREMENTS_FILE);
		Files.createDirectories(file.getParent());
		Files.writeString(file, "{\n  \"version\": 1,\n  \"set\": \"project\",\n  \"summary\": \"Cake orders\"\n}\n");
		return file;
	}

	@Test
	public void namesAsGiven() {
		assertEquals("Prices 2026.xlsx", ExampleFiles.name("Prices 2026.xlsx"));
		assertEquals("order-form.pdf", ExampleFiles.name("C:\\Users\\sam\\order-form.pdf"), "Without a folder");
		assertEquals("order-form.pdf", ExampleFiles.name("../../order-form.pdf"), "Never a folder above");
		assertEquals("env", ExampleFiles.name(".env"), "Never hidden");
		assertEquals("a-b-.csv", ExampleFiles.name("a:b?.csv"));
		assertEquals("one-two.txt", ExampleFiles.name("one\ntwo.txt"));
		assertNull(ExampleFiles.name(".."));
		assertNull(ExampleFiles.name(" "));
		assertNull(ExampleFiles.name(null));
		assertNull(ExampleFiles.name("a".repeat(ExampleFiles.MAX_NAME + 1)));
	}

	@Test
	public void kindFromContentOrExtension() {
		assertEquals("image/png", ExampleFiles.kind("logo.jpg", PNG), "An image by its content");
		assertEquals("application/pdf", ExampleFiles.kind("form", PDF), "A PDF by its content");
		assertEquals(ExampleFiles.UNKNOWN_KIND, ExampleFiles.kind("form.pdf", "not".getBytes()),
				"Not a PDF, whatever its name");
		assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
				ExampleFiles.kind("Prices.XLSX", "PK".getBytes()));
		assertEquals("text/csv", ExampleFiles.kind("prices.csv", "name,price".getBytes()));
		assertEquals(ExampleFiles.UNKNOWN_KIND, ExampleFiles.kind("prices", "name,price".getBytes()));
	}

	@Test
	public void keptOnlyOnThisComputer() throws Exception {
		Git git = new Git(this.folder);
		git.init();
		Files.writeString(this.folder.resolve("README.md"), "Cake orders\n");
		Git.Author author = new Git.Author("Sam Baker", "sam-officeassistant@officefloor");
		git.commitAll("Start", author);

		ExampleFiles examples = this.examples();
		ExampleFiles.File file = examples.save(this.folder, "order-form.pdf", PDF);
		assertEquals(new ExampleFiles.File("order-form.pdf", "application/pdf", PDF.length), file);
		examples.save(this.folder, "order-form.pdf", PDF);
		String exclude = Files.readString(this.folder.resolve(".git/info/exclude"));
		assertEquals(1, exclude.lines().filter("/.examples/"::equals).count(), "Ignored once: " + exclude);

		// Never committed
		Files.writeString(this.folder.resolve("README.md"), "Cake orders, with forms\n");
		git.commitAll("Change", author);
		assertTrue(git.isClean(), "Nothing left to commit");
		assertFalse(git.has("HEAD", ".examples"), "The file is never committed");
		assertTrue(Files.isRegularFile(this.folder.resolve(".examples/order-form.pdf")));
	}

	@Test
	public void listsAndRemoves() throws Exception {
		ExampleFiles examples = this.examples();
		assertEquals(List.of(), examples.list(this.folder));
		examples.save(this.folder, "prices.csv", "name,price\n".getBytes());
		examples.save(this.folder, "logo.png", PNG);
		Files.writeString(this.folder.resolve(".examples/.saving-1"), "part");
		assertEquals(List.of(new ExampleFiles.File("logo.png", "image/png", PNG.length),
				new ExampleFiles.File("prices.csv", "text/csv", 11)), examples.list(this.folder),
				"Only those the person gave");

		McpSchema.CallToolResult listed = examples.call(ExampleFiles.LIST, Map.of());
		assertEquals(ExampleFiles.LISTED, status(listed));
		assertTrue(ComponentServer.text(listed).contains("prices.csv, text/csv, 11 bytes"),
				ComponentServer.text(listed));

		assertTrue(examples.remove(this.folder, "logo.png"));
		assertFalse(examples.remove(this.folder, "logo.png"), "Already removed");
		assertFalse(examples.remove(this.folder, "../README.md"), "Only a file the person gave");
		assertEquals(1, examples.list(this.folder).size());
	}

	@Test
	public void givesEachWhole() throws Exception {
		ExampleFiles examples = this.examples();
		examples.save(this.folder, "order-form.pdf", PDF);
		examples.save(this.folder, "prices.csv", "name,price\nSponge,30\n".getBytes());
		examples.save(this.folder, "logo.png", PNG);
		byte[] spreadsheet = new byte[] { 'P', 'K', 3, 4, (byte) 0xFF, 0, (byte) 0xC3 };
		examples.save(this.folder, "Prices 2026.xlsx", spreadsheet);

		// A PDF, as a resource of its bytes
		McpSchema.CallToolResult pdf = examples.call(ExampleFiles.READ, Map.of("name", "order-form.pdf"));
		assertEquals(ExampleFiles.GIVEN, status(pdf));
		McpSchema.BlobResourceContents blob = (McpSchema.BlobResourceContents) ((McpSchema.EmbeddedResource) pdf
				.content().get(1)).resource();
		assertEquals("application/pdf", blob.mimeType());
		assertArrayEquals(PDF, Base64.getDecoder().decode(blob.blob()));
		assertEquals("officeassistant://examples/order-form.pdf", blob.uri());

		// A spreadsheet, as its bytes
		McpSchema.BlobResourceContents xlsx = (McpSchema.BlobResourceContents) ((McpSchema.EmbeddedResource) examples
				.call(ExampleFiles.READ, Map.of("name", "Prices 2026.xlsx")).content().get(1)).resource();
		assertArrayEquals(spreadsheet, Base64.getDecoder().decode(xlsx.blob()));
		assertEquals("officeassistant://examples/Prices+2026.xlsx", xlsx.uri());

		// Text, as its text
		McpSchema.TextResourceContents csv = (McpSchema.TextResourceContents) ((McpSchema.EmbeddedResource) examples
				.call(ExampleFiles.READ, Map.of("name", "prices.csv")).content().get(1)).resource();
		assertEquals("name,price\nSponge,30\n", csv.text());
		assertEquals("text/csv", csv.mimeType());

		// An image, as an image the AI sees
		McpSchema.ImageContent image = (McpSchema.ImageContent) examples
				.call(ExampleFiles.READ, Map.of("name", "logo.png")).content().get(1);
		assertEquals("image/png", image.mimeType());
		assertArrayEquals(PNG, Base64.getDecoder().decode(image.data()));

		// Only a file the person gave
		assertEquals(ExampleFiles.NOT_FOUND, status(examples.call(ExampleFiles.READ, Map.of("name", "menu.pdf"))));
		Files.writeString(this.folder.resolve("secret.txt"), "not given");
		assertEquals(ExampleFiles.NOT_FOUND,
				status(examples.call(ExampleFiles.READ, Map.of("name", "../secret.txt"))));
		assertEquals(ExampleFiles.NOT_FOUND, status(examples.call(ExampleFiles.READ, Map.of())));
	}

	@Test
	public void tooLargeIsNotGiven() throws Exception {
		ExampleFiles examples = this.examples();
		Files.createDirectories(this.folder.resolve(ExampleFiles.FOLDER));
		Files.write(this.folder.resolve(ExampleFiles.FOLDER).resolve("video.mov"), new byte[ExampleFiles.MAX_FILE + 1]);
		assertEquals(ExampleFiles.TOO_LARGE, status(examples.call(ExampleFiles.READ, Map.of("name", "video.mov"))));
	}

	@Test
	public void summaryKeptInTheRequirements() throws Exception {
		Path requirements = this.requirements();
		ExampleFiles examples = this.examples();
		examples.save(this.folder, "order-form.pdf", PDF);
		examples.save(this.folder, "prices.csv", "name,price\n".getBytes());

		assertEquals(ExampleFiles.SUMMARISED, status(examples.call(ExampleFiles.SUMMARY,
				Map.of("name", "order-form.pdf", "holds", "First draft", "changes", "None yet"))));
		assertEquals(ExampleFiles.SUMMARISED, status(examples.call(ExampleFiles.SUMMARY,
				Map.of("name", "prices.csv", "holds", "Each cake with its price", "changes", "A price list"))));
		assertEquals(ExampleFiles.SUMMARISED,
				status(examples.call(ExampleFiles.SUMMARY, Map.of("name", "order-form.pdf", "holds",
						" A form of name, cake, size and date ", "changes", "Orders ask for the cake's size"))));

		JsonNode kept = MAPPER.readTree(Files.readString(requirements));
		assertEquals("Cake orders", kept.path("summary").asString(), "The rest is kept");
		JsonNode files = kept.path("files");
		assertEquals(2, files.size(), "One summary for each file: " + files);
		JsonNode prices = files.get(0);
		assertEquals("prices.csv", prices.path("name").asString());
		JsonNode form = files.get(1);
		assertEquals("order-form.pdf", form.path("name").asString(), "Its latest summary");
		assertEquals("application/pdf", form.path("kind").asString());
		assertEquals(PDF.length, form.path("size").asInt());
		assertEquals("Sam Baker", form.path("by").path("name").asString());
		assertEquals("sam", form.path("by").path("login").asString());
		assertEquals("2026-12-18T02:00:00Z", form.path("summarised").asString());
		assertEquals("A form of name, cake, size and date", form.path("holds").asString());
		assertEquals("Orders ask for the cake's size", form.path("changes").asString());
	}

	@Test
	public void summaryOnlyOfAFileGivenWhilePrototyping() throws Exception {
		Path requirements = this.requirements();
		String before = Files.readString(requirements);
		ExampleFiles examples = this.examples();
		Map<String, Object> summary = Map.of("name", "menu.pdf", "holds", "A menu", "changes", "A menu page");
		assertEquals(ExampleFiles.NOT_GIVEN, status(examples.call(ExampleFiles.SUMMARY, summary)));

		examples.save(this.folder, "menu.pdf", PDF);
		assertEquals(ExampleFiles.FAILED,
				status(examples.call(ExampleFiles.SUMMARY, Map.of("name", "menu.pdf", "holds", "A menu"))));
		assertEquals(ExampleFiles.FAILED, status(examples.call(ExampleFiles.SUMMARY,
				Map.of("name", "menu.pdf", "holds", "a".repeat(ExampleFiles.MAX_SUMMARY + 1), "changes", "x"))));
		this.prototyping = null;
		assertEquals(ExampleFiles.NOT_PROTOTYPING, status(examples.call(ExampleFiles.SUMMARY, summary)));
		assertEquals(before, Files.readString(requirements), "Nothing kept");
	}

	@Test
	public void unsummarisedAreThoseGivenBeforeTheChange() throws Exception {
		ExampleFiles examples = this.examples();
		assertEquals(List.of(), examples.unsummarised(this.folder));
		assertEquals(List.of(), examples.unsummarised(null));
		examples.save(this.folder, "menu.pdf", "%PDF-1.7".getBytes());
		examples.save(this.folder, "prices.csv", "Bread,4.50".getBytes());
		assertEquals(List.of("menu.pdf", "prices.csv"), examples.unsummarised(this.folder), "No change yet");
		this.requirements();
		examples.call(ExampleFiles.SUMMARY, Map.of("name", "menu.pdf", "holds", "The menu", "changes", "Shows it"));
		assertEquals(List.of("prices.csv"), examples.unsummarised(this.folder));

		// Given again, so its summary is of the file before
		examples.save(this.folder, "menu.pdf", "%PDF-1.7 longer".getBytes());
		assertEquals(List.of("menu.pdf", "prices.csv"), examples.unsummarised(this.folder));
		assertEquals("I gave you the file `prices.csv` for this change. Look at it with examples.read, then give back"
				+ " its summary with examples.summary.", ExampleFiles.look(List.of("prices.csv")));
	}

	@Test
	public void promptAsksToLook() {
		assertEquals("I gave you the file `prices.csv` for this change. Look at it with examples.read, then give back"
				+ " its summary with examples.summary. Then tell me, in plain words, what it shows, and change the"
				+ " application to match how I work.", ExampleFiles.prompt(List.of("prices.csv")));
		assertEquals("I gave you the files `a.csv`, `b.pdf` and `c'd.txt` for this change. Look at each with"
				+ " examples.read, then give back each one's summary with examples.summary. Then tell me, in plain"
				+ " words, what they show, and change the application to match how I work.",
				ExampleFiles.prompt(List.of("a.csv", "b.pdf", "c`d.txt")));
	}

	@Test
	public void offersItsTools() {
		assertEquals(List.of("examples.list", "examples.read", "examples.summary"),
				this.examples().getTools().stream().map(McpSchema.Tool::name).toList());
		assertEquals(ExampleFiles.FAILED, status(this.examples().call("write", Map.of())));
	}

}
