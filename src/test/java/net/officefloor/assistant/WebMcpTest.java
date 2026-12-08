package net.officefloor.assistant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import net.officefloor.build.mcp.ComponentServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tests {@link WebMcp}, with a stand in for Playwright's MCP server.
 *
 * @author Daniel Sagenschneider
 */
public class WebMcpTest {

	private static final byte[] PNG = Base64.getDecoder().decode(
			"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

	@TempDir
	Path folder;

	/**
	 * A call Playwright was given.
	 */
	private record Called(String name, Map<String, Object> arguments) {
	}

	private final List<Called> called = new ArrayList<>();

	/**
	 * Answers a call, by its name and arguments.
	 */
	private Function<Called, String> answer = (call) -> "### Ran Playwright code\nawait page.click();";

	private boolean opens = true;

	private String change = "0001";

	private Path project;

	private WebMcp mcp() {
		this.project = this.folder.resolve("project");
		ComponentServer playwright = new ComponentServer() {

			@Override
			public String getComponent() {
				return "web";
			}

			@Override
			public List<McpSchema.Tool> getTools() {
				List<McpSchema.Tool> tools = new ArrayList<>();
				for (String name : List.of("browser_snapshot", "browser_type", "browser_evaluate",
						"browser_run_code_unsafe", "browser_take_screenshot", "browser_tabs", "browser_press_key")) {
					Map<String, Object> properties = new LinkedHashMap<>();
					properties.put("target", Map.of("type", "string"));
					properties.put("filename", Map.of("type", "string"));
					properties.put("isolatedContext", Map.of("type", "string"));
					tools.add(McpSchema.Tool.builder().name(name).description("Does " + name)
							.inputSchema(Map.of("type", "object", "properties", properties, "required",
									List.of("target", "filename")))
							.build());
				}
				return tools;
			}

			@Override
			public McpSchema.CallToolResult call(String name, Map<String, Object> arguments,
					McpSyncServerExchange exchange, Consumer<String> progress) {
				Called call = new Called(name, arguments);
				WebMcpTest.this.called.add(call);
				return McpSchema.CallToolResult.builder().addTextContent(WebMcpTest.this.answer.apply(call)).build();
			}

			@Override
			public void close() {
			}
		};
		return new WebMcp(new WebMcp.Window() {

			@Override
			public boolean open() {
				return WebMcpTest.this.opens;
			}

			@Override
			public String getDebuggingAddress() {
				return "http://127.0.0.1:9223";
			}
		}, new WebMcp.Project() {

			@Override
			public Path folder() {
				return WebMcpTest.this.project;
			}

			@Override
			public String change() {
				return WebMcpTest.this.change;
			}
		}, playwright, Clock.fixed(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC));
	}

	private static String result(String json) {
		return "### Result\n" + json + "\n### Ran Playwright code\n```js\nawait page.evaluate();\n```";
	}

	private static String status(McpSchema.CallToolResult result) {
		return String.valueOf(((Map<?, ?>) result.structuredContent()).get("status"));
	}

	private List<String> names() {
		return this.called.stream().map(Called::name).toList();
	}

	@Test
	public void offersOnlyItsTools() throws Exception {
		List<McpSchema.Tool> tools = this.mcp().getTools();
		assertEquals(List.of("web.browser_snapshot", "web.browser_type", "web.browser_take_screenshot",
				"web.browser_tabs", "web.browser_press_key", "web.save_image"),
				tools.stream().map(McpSchema.Tool::name).toList(), "Running code is never offered");
		McpSchema.Tool screenshot = tools.get(2);
		assertEquals(List.of("target"), List.copyOf(((Map<?, ?>) screenshot.inputSchema().get("properties")).keySet()),
				"No file is written where OfficeAssistant runs");
		assertEquals(List.of("target"), screenshot.inputSchema().get("required"));
		assertTrue(screenshot.description().startsWith("In the web window"), screenshot.description());
	}

	@Test
	public void requiresNothingWithADefault() {
		Map<String, Object> offered = WebMcp.offered(Map.of("type", "object", "properties",
				Map.of("scale", Map.of("type", "string", "default", "css"), "target", Map.of("type", "string")),
				"required", List.of("scale", "target")));
		assertEquals(List.of("target"), offered.get("required"), "The screenshot needs no scale");
	}

	@Test
	public void passesThroughWithoutFiles() {
		McpSchema.CallToolResult result = this.mcp().call("browser_take_screenshot",
				Map.of("filename", "/home/assistant/.bashrc", "type", "png"), null, (message) -> {
				});
		assertFalse(Boolean.TRUE.equals(result.isError()));
		assertEquals(List.of(new Called("browser_take_screenshot", Map.of("type", "png"))), this.called);
	}

	@Test
	public void refusesRunningCode() {
		McpSchema.CallToolResult result = this.mcp().call("browser_run_code_unsafe", Map.of("code", "() => 1"), null,
				(message) -> {
				});
		assertEquals(WebMcp.FAILED, status(result));
		assertTrue(this.called.isEmpty());
	}

	@Test
	public void windowNotOpen() {
		this.opens = false;
		McpSchema.CallToolResult result = this.mcp().call("browser_snapshot", Map.of(), null, (message) -> {
		});
		assertEquals(WebMcp.WINDOW_NOT_OPEN, status(result));
		assertTrue(this.called.isEmpty());
	}

	@Test
	public void personTypesPassword() {
		this.answer = (call) -> "browser_evaluate".equals(call.name()) ? result("\"secret\"") : "typed";
		WebMcp mcp = this.mcp();
		assertFalse(mcp.isTakeOver());
		McpSchema.CallToolResult result = mcp.call("browser_type", Map.of("target", "e13", "text", "hunter2"), null,
				(message) -> {
				});
		assertEquals(WebMcp.TAKE_OVER, status(result));
		assertEquals(List.of("browser_evaluate"), this.names(), "Never typed");
		assertEquals("e13", this.called.get(0).arguments().get("target"), "Checks the box the AI targets");
		assertEquals(WebMcp.TARGET_SECRET, this.called.get(0).arguments().get("function"));
		assertTrue(mcp.isTakeOver(), "The page offers Done");
		mcp.done();
		assertFalse(mcp.isTakeOver());
	}

	@Test
	public void typesIntoOpenField() {
		this.answer = (call) -> "browser_evaluate".equals(call.name()) ? result("\"open\"") : "typed";
		McpSchema.CallToolResult result = this.mcp().call("browser_type", Map.of("target", "e11", "text", "a@b.com"),
				null, (message) -> {
				});
		assertEquals("typed", ComponentServer.text(result));
		assertEquals(List.of("browser_evaluate", "browser_type"), this.names());
	}

	@Test
	public void personFillsPaymentInForm() {
		this.answer = (call) -> "browser_evaluate".equals(call.name())
				? result("e15".equals(call.arguments().get("target")) ? "\"secret\"" : "\"open\"")
				: "filled";
		McpSchema.CallToolResult result = this.mcp().call("browser_fill_form",
				Map.of("fields", List.of(Map.of("target", "e11", "value", "a@b.com"), Map.of("target", "e15",
						"value", "4111111111111111"))),
				null, (message) -> {
				});
		assertEquals(WebMcp.TAKE_OVER, status(result));
		assertEquals(List.of("browser_evaluate", "browser_evaluate"), this.names(), "Never filled");
	}

	@Test
	public void personPressesKeysInPayment() {
		this.answer = (call) -> "browser_run_code_unsafe".equals(call.name()) ? result("\"secret\"") : "pressed";
		McpSchema.CallToolResult result = this.mcp().call("browser_press_key", Map.of("key", "4"), null,
				(message) -> {
				});
		assertEquals(WebMcp.TAKE_OVER, status(result));
		assertEquals(WebMcp.FOCUS_SECRET, this.called.get(0).arguments().get("code"));
		assertEquals(List.of("browser_run_code_unsafe"), this.names(), "Never pressed");
	}

	@Test
	public void checkFailingStillCalls() {
		this.answer = (call) -> "browser_evaluate".equals(call.name())
				? "### Error\nError: Ref e99 not found in the current page snapshot."
				: "### Error\nError: Ref e99 not found in the current page snapshot.";
		McpSchema.CallToolResult result = this.mcp().call("browser_type", Map.of("target", "e99", "text", "x"), null,
				(message) -> {
				});
		assertTrue(ComponentServer.text(result).contains("not found"), "The AI sees Playwright's own error");
	}

	@Test
	public void savesImage() throws Exception {
		this.answer = (call) -> switch (call.name()) {
		case "browser_evaluate" -> result("{\"src\":\"https://acme.example/logo.png\",\"page\":\"https://acme.example/\"}");
		case "browser_run_code_unsafe" ->
			result("{\"status\":200,\"data\":\"" + Base64.getEncoder().encodeToString(PNG) + "\"}");
		default -> "";
		};
		McpSchema.CallToolResult result = this.mcp().call("save_image", Map.of("target", "e3", "name", "logo"), null,
				(message) -> {
				});
		assertEquals(WebMcp.SAVED, status(result), ComponentServer.text(result));
		assertArrayEquals(PNG, Files.readAllBytes(this.project.resolve("web/public/images/logo.png")));
		assertTrue(((String) this.called.get(1).arguments().get("code")).contains("\"https://acme.example/logo.png\""),
				"Fetched with the window's sign ins");
		JsonNode kept = JsonMapper.builder().build()
				.readTree(Files.readString(this.project.resolve("changes/0001/images.json")));
		assertEquals("web/public/images/logo.png", kept.path("images").path(0).path("file").asString());
		assertEquals("https://acme.example/logo.png", kept.path("images").path(0).path("from").asString());
		assertEquals("https://acme.example/", kept.path("images").path(0).path("page").asString());
		assertEquals("2026-12-08T10:00:00Z", kept.path("images").path(0).path("saved").asString());

		// Saved again replaces it, keeping one source
		this.mcp().call("save_image", Map.of("target", "e3", "name", "logo"), null, (message) -> {
		});
		kept = JsonMapper.builder().build().readTree(Files.readString(this.project.resolve("changes/0001/images.json")));
		assertEquals(1, kept.path("images").size());
	}

	@Test
	public void savesImageThePageMade() throws Exception {
		this.answer = (call) -> "browser_evaluate".equals(call.name())
				&& WebMcp.IMAGE_SOURCE.equals(call.arguments().get("function"))
						? result("{\"src\":\"blob:https://make.example/1\",\"page\":\"https://make.example/\"}")
						: result("{\"status\":200,\"data\":\"" + Base64.getEncoder().encodeToString(PNG) + "\"}");
		McpSchema.CallToolResult result = this.mcp().call("save_image", Map.of("target", "e3", "name", "made"), null,
				(message) -> {
				});
		assertEquals(WebMcp.SAVED, status(result), ComponentServer.text(result));
		assertEquals(WebMcp.PAGE_IMAGE, this.called.get(1).arguments().get("function"), "Read by the page");
	}

	@Test
	public void savesOnlyImages() {
		String svg = Base64.getEncoder().encodeToString("<svg><script>alert(1)</script></svg>".getBytes());
		this.answer = (call) -> "browser_evaluate".equals(call.name())
				? result("{\"src\":\"https://acme.example/logo.svg\",\"page\":\"https://acme.example/\"}")
				: result("{\"status\":200,\"data\":\"" + svg + "\"}");
		McpSchema.CallToolResult result = this.mcp().call("save_image", Map.of("target", "e3", "name", "logo"), null,
				(message) -> {
				});
		assertEquals(WebMcp.NOT_IMAGE, status(result));
		assertFalse(Files.exists(this.project.resolve("web/public/images")), "Nothing saved");
	}

	@Test
	public void savesNoLargeImage() {
		this.answer = (call) -> "browser_evaluate".equals(call.name())
				? result("{\"src\":\"https://acme.example/huge.png\",\"page\":\"https://acme.example/\"}")
				: result("{\"size\":20000000}");
		assertEquals(WebMcp.TOO_LARGE, status(this.mcp().call("save_image", Map.of("target", "e3", "name", "huge"),
				null, (message) -> {
				})));
	}

	@Test
	public void savesNothingWhereNoImage() {
		this.answer = (call) -> result("{\"src\":\"\",\"page\":\"https://acme.example/\"}");
		assertEquals(WebMcp.NOT_FOUND, status(this.mcp().call("save_image", Map.of("target", "e2", "name", "logo"),
				null, (message) -> {
				})));
	}

	@Test
	public void savesOnlyNamedImages() {
		assertEquals(WebMcp.FAILED, status(this.mcp().call("save_image",
				Map.of("target", "e3", "name", "../../.bashrc"), null, (message) -> {
				})));
		assertTrue(this.called.isEmpty());
	}

	@Test
	public void knowsImagesByContent() {
		assertEquals("png", WebMcp.imageExtension(PNG));
		assertEquals("jpg", WebMcp.imageExtension(new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0 }));
		assertEquals("gif", WebMcp.imageExtension("GIF89a....".getBytes()));
		assertEquals("webp", WebMcp.imageExtension("RIFF\0\0\0\0WEBPVP8 ".getBytes()));
		assertNull(WebMcp.imageExtension("<svg/>".getBytes()));
		assertNull(WebMcp.imageExtension(new byte[0]));
	}

	@Test
	public void readsPlaywrightsResult() {
		assertEquals("secret", WebMcp.result(McpSchema.CallToolResult.builder().addTextContent(result("\"secret\""))
				.build()).asString());
		assertNull(WebMcp.result(McpSchema.CallToolResult.builder().addTextContent("### Error\nfailed").build()));
		assertNull(WebMcp.result(
				McpSchema.CallToolResult.builder().addTextContent(result("\"secret\"")).isError(true).build()));
	}

}
