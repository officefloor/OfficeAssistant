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
		assertEquals(List.of("web.browser_snapshot", "web.browser_take_screenshot", "web.browser_tabs",
				"web.browser_press_key", "web.aws_console_browser_snapshot", "web.aws_console_browser_type",
				"web.aws_console_browser_take_screenshot", "web.aws_console_browser_tabs",
				"web.aws_console_browser_press_key", "web.aws_window_browser_snapshot",
				"web.aws_window_browser_take_screenshot", "web.save_image", "web.take_back"),
				tools.stream().map(McpSchema.Tool::name).toList(),
				"Running code is never offered, nor typing in the web window");
		McpSchema.Tool console = tools.get(4);
		assertTrue(console.description().startsWith("In your own AWS console"), console.description());
		assertTrue(console.description().contains("read only"), console.description());
		assertEquals(List.of("target"), List.copyOf(((Map<?, ?>) console.inputSchema().get("properties")).keySet()));
		McpSchema.Tool seen = tools.get(9);
		assertTrue(seen.description().contains("root user"), seen.description());
		McpSchema.Tool screenshot = tools.get(1);
		assertEquals(List.of("target"), List.copyOf(((Map<?, ?>) screenshot.inputSchema().get("properties")).keySet()),
				"No file is written where Office Assistant runs");
		assertEquals(List.of("target"), screenshot.inputSchema().get("required"));
		assertTrue(screenshot.description().startsWith("In the web window"), screenshot.description());
	}

	/**
	 * Gives the {@link WebMcp} an AWS console window, with its own stand in for
	 * Playwright.
	 */
	private WebMcp withConsole(boolean connected, List<Called> consoleCalled) {
		WebMcp mcp = this.mcp();
		mcp.console = new WebMcp.Console() {

			@Override
			public boolean open() {
				return true;
			}

			@Override
			public String getDebuggingAddress() {
				return "http://127.0.0.1:9224";
			}

			@Override
			public boolean isReady() {
				return connected;
			}
		};
		mcp.consolePlaywright = new ComponentServer() {

			@Override
			public String getComponent() {
				return "web";
			}

			@Override
			public List<McpSchema.Tool> getTools() {
				return List.of();
			}

			@Override
			public McpSchema.CallToolResult call(String name, Map<String, Object> arguments,
					McpSyncServerExchange exchange, Consumer<String> progress) {
				consoleCalled.add(new Called(name, arguments));
				return McpSchema.CallToolResult.builder().addTextContent("Stacks").build();
			}

			@Override
			public void close() {
			}
		};
		return mcp;
	}

	@Test
	public void consoleOnlyWhileConnected() {
		List<Called> consoleCalled = new ArrayList<>();
		McpSchema.CallToolResult result = this.withConsole(false, consoleCalled).call("aws_console_browser_snapshot",
				Map.of(), null, (message) -> {
				});
		assertEquals(WebMcp.NOT_CONNECTED, status(result));
		assertTrue(consoleCalled.isEmpty());
		assertTrue(this.called.isEmpty(), "Never the web window");
	}

	@Test
	public void consoleWhileConnected() {
		List<Called> consoleCalled = new ArrayList<>();
		WebMcp mcp = this.withConsole(true, consoleCalled);
		McpSchema.CallToolResult result = mcp.call("aws_console_browser_snapshot", Map.of(), null, (message) -> {
		});
		assertEquals("Stacks", ComponentServer.text(result));
		assertEquals(List.of("browser_snapshot"), consoleCalled.stream().map(Called::name).toList());
		assertTrue(this.called.isEmpty(), "Never the web window");

		// Only AWS's own sites
		McpSchema.CallToolResult away = mcp.call("aws_console_browser_navigate", Map.of("url", "https://example.com/"),
				null, (message) -> {
				});
		assertEquals(WebMcp.NOT_AWS, status(away));
		mcp.call("aws_console_browser_navigate",
				Map.of("url", "https://ap-southeast-2.console.aws.amazon.com/cloudformation/home"), null, (message) -> {
				});
		assertEquals(List.of("browser_snapshot", "browser_navigate"), consoleCalled.stream().map(Called::name).toList());

		// Running code is never offered here either
		assertEquals(WebMcp.FAILED, status(mcp.call("aws_console_browser_run_code_unsafe", Map.of("code", "() => 1"),
				null, (message) -> {
				})));
	}

	/**
	 * Gives the {@link WebMcp} the person's AWS window, with its own stand in
	 * for Playwright.
	 */
	private WebMcp withAwsWindow(boolean open, String secret, List<Called> seenCalled) {
		WebMcp mcp = this.mcp();
		mcp.awsWindow = new WebMcp.Seen() {

			@Override
			public boolean isOpen() {
				return open;
			}

			@Override
			public String getDebuggingAddress() {
				return "http://127.0.0.1:9225";
			}
		};
		mcp.awsWindowPlaywright = new ComponentServer() {

			@Override
			public String getComponent() {
				return "web";
			}

			@Override
			public List<McpSchema.Tool> getTools() {
				return List.of();
			}

			@Override
			public McpSchema.CallToolResult call(String name, Map<String, Object> arguments,
					McpSyncServerExchange exchange, Consumer<String> progress) {
				seenCalled.add(new Called(name, arguments));
				return McpSchema.CallToolResult.builder()
						.addTextContent("browser_run_code_unsafe".equals(name) ? result("\"" + secret + "\"") : "Billing")
						.build();
			}

			@Override
			public void close() {
			}
		};
		return mcp;
	}

	@Test
	public void awsWindowOnlySeen() {
		List<Called> seenCalled = new ArrayList<>();
		WebMcp mcp = this.withAwsWindow(true, "open", seenCalled);
		assertEquals("Billing", ComponentServer.text(mcp.call("aws_window_browser_snapshot", Map.of(), null,
				(message) -> {
				})));
		assertEquals(WebMcp.SECRET_FILLED, seenCalled.get(0).arguments().get("code"), "Checks no secret shows");
		assertEquals("Billing", ComponentServer.text(mcp.call("aws_window_browser_take_screenshot", Map.of(), null,
				(message) -> {
				})));
		assertEquals(List.of("browser_run_code_unsafe", "browser_snapshot", "browser_take_screenshot"),
				seenCalled.stream().map(Called::name).toList());

		// Never clicks, types or goes anywhere
		for (String tool : List.of("aws_window_browser_click", "aws_window_browser_type",
				"aws_window_browser_navigate")) {
			assertEquals(WebMcp.FAILED, status(mcp.call(tool, Map.of("target", "e1"), null, (message) -> {
			})), tool);
		}
		assertEquals(3, seenCalled.size());
		assertTrue(this.called.isEmpty(), "Never the web window");
	}

	@Test
	public void awsWindowNoSnapshotWhileSecretShown() {
		List<Called> seenCalled = new ArrayList<>();
		WebMcp mcp = this.withAwsWindow(true, "secret", seenCalled);
		assertEquals(WebMcp.SECRET_SHOWN, status(mcp.call("aws_window_browser_snapshot", Map.of(), null, (message) -> {
		})));
		assertEquals(List.of("browser_run_code_unsafe"), seenCalled.stream().map(Called::name).toList());
	}

	@Test
	public void awsWindowNotOpen() {
		List<Called> seenCalled = new ArrayList<>();
		WebMcp mcp = this.withAwsWindow(false, "open", seenCalled);
		assertEquals(WebMcp.WINDOW_NOT_OPEN, status(mcp.call("aws_window_browser_snapshot", Map.of(), null,
				(message) -> {
				})));
		assertTrue(seenCalled.isEmpty(), "Never opened for the AI");
	}

	@Test
	public void awsSites() {
		assertTrue(WebMcp.isAws("https://console.aws.amazon.com/"));
		assertTrue(WebMcp.isAws("https://ap-southeast-2.console.aws.amazon.com/cloudformation/home"));
		assertTrue(WebMcp.isAws("https://docs.aws.amazon.com/AWSCloudFormation/latest/UserGuide/"));
		assertTrue(WebMcp.isAws("https://signin.aws.amazon.com/federation"));
		assertFalse(WebMcp.isAws("http://console.aws.amazon.com/"), "Only over HTTPS");
		assertFalse(WebMcp.isAws("https://aws.amazon.com.example.com/"));
		assertFalse(WebMcp.isAws("https://example.com/?aws.amazon.com"));
		assertFalse(WebMcp.isAws("not an address"));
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
	public void neverTypes() {
		McpSchema.CallToolResult result = this.mcp().call("browser_type", Map.of("target", "e13", "text", "hunter2"),
				null, (message) -> {
				});
		assertEquals(WebMcp.FAILED, status(result));
		assertTrue(this.called.isEmpty(), "Never typed");
	}

	/**
	 * Answers the page shown, and where the element clicked links to.
	 */
	private void showing(String page, String link) {
		this.answer = (call) -> switch (call.name()) {
		case "browser_run_code_unsafe" -> result("\"" + page + "\"");
		case "browser_evaluate" -> result("\"" + link + "\"");
		default -> "done";
		};
	}

	@Test
	public void followsLinks() {
		this.showing("https://acme.example/", "https://acme.example/about");
		McpSchema.CallToolResult result = this.mcp().call("browser_click", Map.of("target", "e4"), null,
				(message) -> {
				});
		assertEquals("done", ComponentServer.text(result));
		assertEquals(List.of("browser_run_code_unsafe", "browser_evaluate", "browser_click"), this.names());
		assertEquals(WebMcp.TARGET_LINK, this.called.get(1).arguments().get("function"));
	}

	@Test
	public void clicksOnlyLinks() {
		this.showing("https://acme.example/", "");
		assertEquals(WebMcp.ONLY_LOOKING, status(this.mcp().call("browser_click", Map.of("target", "e5"), null,
				(message) -> {
				})));
		assertFalse(this.names().contains("browser_click"), "A button is never pressed");
	}

	@Test
	public void pressesOnlyKeysThatScroll() {
		this.showing("https://acme.example/", "");
		WebMcp mcp = this.mcp();
		assertEquals("done", ComponentServer.text(mcp.call("browser_press_key", Map.of("key", "PageDown"), null,
				(message) -> {
				})));
		assertEquals(WebMcp.ONLY_LOOKING, status(mcp.call("browser_press_key", Map.of("key", "Enter"), null,
				(message) -> {
				})));
		assertEquals(1, this.names().stream().filter("browser_press_key"::equals).count());
	}

	@Test
	public void awsOnlySeenInTheWebWindow() {
		WebMcp mcp = this.mcp();
		assertEquals(WebMcp.AWS_SEEN_ONLY, status(mcp.call("browser_navigate",
				Map.of("url", "https://console.aws.amazon.com/"), null, (message) -> {
				})));
		assertTrue(this.called.isEmpty(), "Never goes to the person's administrator sign in");

		this.showing("https://acme.example/", "https://console.aws.amazon.com/billing");
		assertEquals(WebMcp.AWS_SEEN_ONLY, status(mcp.call("browser_click", Map.of("target", "e6"), null,
				(message) -> {
				})));

		this.showing("https://us-east-1.console.aws.amazon.com/iam/home", "https://docs.example/");
		assertEquals(WebMcp.AWS_SEEN_ONLY, status(mcp.call("browser_press_key", Map.of("key", "PageDown"), null,
				(message) -> {
				})));
		assertEquals("done", ComponentServer.text(mcp.call("browser_snapshot", Map.of(), null, (message) -> {
		})), "Still seen");
	}

	@Test
	public void givenByOfficeAssistantIsHandedBackOnceOver() {
		WebMcp mcp = this.mcp();

		// Given for a page OfficeAssistant opened, so handed back once over
		mcp.gave();
		assertTrue(mcp.isTakeOver(), "The person has it");
		mcp.handBack();
		assertFalse(mcp.isTakeOver(), "Handed back");

		// Taken by pressing Browse the web, so the person's until they finish
		mcp.personHas();
		mcp.gave();
		mcp.handBack();
		assertTrue(mcp.isTakeOver(), "Still the person's");
		mcp.done();
		assertFalse(mcp.isTakeOver());

		// Given, then taken, so the person's until they finish
		mcp.gave();
		mcp.personHas();
		mcp.handBack();
		assertTrue(mcp.isTakeOver(), "Taken by the person");
		mcp.done();

		// Given, then finished with, so nothing more to hand back
		mcp.gave();
		mcp.done();
		mcp.handBack();
		assertFalse(mcp.isTakeOver());
	}

	@Test
	public void onlySeenWhileThePersonHasIt() {
		this.showing("https://acme.example/", "https://acme.example/about");
		WebMcp mcp = this.mcp();
		mcp.personHas();
		assertTrue(mcp.isTakeOver(), "The person has it");
		assertEquals(WebMcp.TAKE_OVER, status(mcp.call("browser_click", Map.of("target", "e4"), null, (message) -> {
		})));
		assertEquals(WebMcp.TAKE_OVER, status(mcp.call("save_image", Map.of("target", "e3", "name", "logo"), null,
				(message) -> {
				})));
		assertTrue(this.called.isEmpty());

		// Seen, while no secret is shown
		this.answer = (call) -> "browser_run_code_unsafe".equals(call.name()) ? result("\"secret\"") : "page";
		assertEquals(WebMcp.SECRET_SHOWN, status(mcp.call("browser_snapshot", Map.of(), null, (message) -> {
		})));
		assertEquals("page", ComponentServer.text(mcp.call("browser_take_screenshot", Map.of(), null, (message) -> {
		})));

		// Handed back
		mcp.done();
		assertFalse(mcp.isTakeOver());
		this.showing("https://acme.example/", "https://acme.example/about");
		assertEquals("done", ComponentServer.text(mcp.call("browser_click", Map.of("target", "e4"), null,
				(message) -> {
				})));
	}

	@Test
	public void takenBackOnceThePersonSaysTheyHaveFinished() {
		WebMcp mcp = this.mcp();

		// Said before having it, so says nothing of being finished in it
		mcp.personSaid();
		mcp.personHas();
		McpSchema.CallToolResult refused = mcp.call("take_back", Map.of(), null, (message) -> {
		});
		assertEquals(WebMcp.TAKE_OVER, status(refused));
		assertTrue(refused.isError());
		assertTrue(mcp.isTakeOver(), "Never taken while they do their part");

		// They answered, and the AI understood they have finished
		mcp.personSaid();
		assertTrue(mcp.isTakeOver(), "Only the AI knows what they said");
		assertEquals(WebMcp.TAKEN_BACK, status(mcp.call("take_back", Map.of(), null, (message) -> {
		})));
		assertFalse(mcp.isTakeOver());

		// Given another page, so what was said before is not of it
		mcp.personSaid();
		mcp.gave();
		assertEquals(WebMcp.TAKE_OVER, status(mcp.call("take_back", Map.of(), null, (message) -> {
		})));
		mcp.done();

		// Already the AI's
		assertEquals(WebMcp.TAKEN_BACK, status(mcp.call("take_back", Map.of(), null, (message) -> {
		})));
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
