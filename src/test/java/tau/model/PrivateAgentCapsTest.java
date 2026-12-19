package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;

/**
 * The private template's caps, read grant by grant: nothing that reaches off
 * the computer, uses keys or accounts, or hands work to another agent, and no
 * Unrestricted even when asked for. Its chip state follows its record: made
 * from the template, within its caps and on a local model.
 */
@org.junit.jupiter.api.parallel.ResourceLock(value = "tau.model.PrivateAgent.ollamaUrl", mode = org.junit.jupiter.api.parallel.ResourceAccessMode.READ)
class PrivateAgentCapsTest {

	/** Abilities a private agent must never hold, on any resource. */
	private static final List<String> FORBIDDEN_ABILITIES = List.of("secret/use", "secret/extract", "secret/write",
		"oauth/use", "oauth/connect", "claudecode/run", "agent/request", "agent/message", "agent/create",
		"agent/write", "agent/fork", "mcp/manage", "mcp/token", "room/post", "room/create", "schedule/manage",
		"outbound/any", "asset/store");

	@Test
	void itsCapsHoldNothingThatReachesOut() {
		ACell caps = AgentPermissions.caps(AgentTemplate.PRIVATE);
		assertEquals(PrivateAgent.CAPS, caps);
		var list = RT.ensureVector(caps);
		for (long i = 0; i < list.count(); i++) {
			String can = String.valueOf(RT.getIn(list.get(i), "can"));
			String with = String.valueOf(RT.getIn(list.get(i), "with"));
			assertFalse(FORBIDDEN_ABILITIES.contains(can), can + " on " + with);
			assertFalse(can.startsWith("outbound"), can);
			assertFalse(with.startsWith("outbound") || with.startsWith("s/") || with.startsWith("oauth")
				|| with.startsWith("o/mcp") || with.contains("mcp") || with.startsWith("claudecode")
				|| with.startsWith("g/") || with.startsWith("x/"), "no grant over " + with);
			if ("invoke".equals(can)) {
				assertFalse(with.isEmpty() || with.equals("v/ops/") || with.equals("v/"), "invoke names its operations: " + with);
				for (String out : List.of("http", "mcp", "langchain", "claudecode", "agent", "a2a", "grid", "remoteagent",
					"moltbook", "telegram", "discord", "convex", "p2p", "oauth")) {
					assertFalse(with.startsWith("v/ops/" + out), with);
				}
			}
			if ("crud/write".equals(can) || "crud/delete".equals(can)) {
				assertFalse(with.startsWith("w/"), "no writes where cloud agents read: " + with);
			}
		}
	}

	@Test
	void unrestrictedIsNeverItsSet() {
		assertEquals(PrivateAgent.CAPS, AgentPermissions.caps(AgentTemplate.PRIVATE, true));
		assertFalse(AgentPermissions.unrestricted(AgentPermissions.caps(AgentTemplate.PRIVATE, true)));
	}

	@Test
	void itsGrantsReadInPlainWords() {
		for (String w : AgentPermissions.words(PrivateAgent.CAPS)) {
			assertFalse(w.contains("v/ops/"), "a path left in the words: " + w);
			assertFalse(w.contains("internet"), "no grant mentions the internet: " + w);
		}
	}

	@Test
	void theChipFollowsTheRecord() {
		Assumptions.assumeTrue(PrivateAgent.loopback(PrivateAgent.ollamaUrl()), "Ollama is set to another computer here");
		AMap<AString, ACell> made = Maps.of(PrivateAgent.MARKER, CVMBool.TRUE, "caps", PrivateAgent.CAPS,
			"llmOperation", "v/ops/langchain/ollama", "model", "qwen3:8b");
		assertEquals(PrivateAgent.State.PRIVATE, PrivateAgent.state(made));
		assertEquals(PrivateAgent.State.PRIVATE, PrivateAgent.state(made.assoc(convex.core.data.Strings.create("caps"),
			Vectors.of(PrivateAgent.CAPS.get(0)))), "fewer grants is still private");
		assertEquals(PrivateAgent.State.NO_LONGER_PRIVATE, PrivateAgent.state(made.assoc(
			convex.core.data.Strings.create("caps"), PrivateAgent.CAPS.conj(Maps.of("with", "s/", "can", "secret/use")))));
		assertEquals(PrivateAgent.State.NO_LONGER_PRIVATE, PrivateAgent.state(made.dissoc(
			convex.core.data.Strings.create("caps"))), "no caps at all is Unrestricted");
		assertEquals(PrivateAgent.State.NO_LONGER_PRIVATE, PrivateAgent.state(made.assoc(
			convex.core.data.Strings.create("llmOperation"), convex.core.data.Strings.create("v/models/openai/gpt-5.4-mini"))));
		assertEquals(PrivateAgent.State.NOT_PRIVATE, PrivateAgent.state(made.dissoc(
			convex.core.data.Strings.create(PrivateAgent.MARKER))));
		assertEquals(PrivateAgent.State.NOT_PRIVATE, PrivateAgent.state(null));
	}

	@Test
	void notHavingToAskInItsFoldersKeepsItPrivateAndNothingWiderDoes() {
		assertTrue(PrivateAgent.withinCaps(PrivateAgent.CAPS.conj(AgentPermissions.cap("file://files/", "crud/write"))));
		assertTrue(PrivateAgent.withinCaps(PrivateAgent.CAPS.conj(AgentPermissions.cap("file://files/", "crud/delete"))));
		for (ACell wider : new ACell[] { AgentPermissions.cap("s/", "crud/write"), AgentPermissions.cap("", "crud/write"),
			AgentPermissions.cap("file://files/", "*"), AgentPermissions.cap("g/", "agent/request") }) {
			assertFalse(PrivateAgent.withinCaps(PrivateAgent.CAPS.conj(wider)), wider.toString());
		}
	}

	@Test
	void onlyOllamaOnThisComputerIsLocal() {
		Assumptions.assumeTrue(PrivateAgent.loopback(PrivateAgent.ollamaUrl()), "Ollama is set to another computer here");
		assertTrue(PrivateAgent.localModel("v/models/ollama/qwen3:8b"));
		assertTrue(PrivateAgent.localModel("v/ops/langchain/ollama"));
		assertFalse(PrivateAgent.localModel("v/models/anthropic/claude-opus-5-5"));
		assertFalse(PrivateAgent.localModel("v/ops/langchain/openrouter"));
		assertFalse(PrivateAgent.localModel("v/test/ops/llm"));
		assertFalse(PrivateAgent.localModel(null));
	}

	@Test
	void loopbackAndHosts() {
		assertTrue(PrivateAgent.loopback("http://localhost:11434"));
		assertTrue(PrivateAgent.loopback("http://127.0.0.1:11434/"));
		assertTrue(PrivateAgent.loopback("http://[::1]:11434"));
		assertFalse(PrivateAgent.loopback("http://gpu-box.lan:11434"));
		assertFalse(PrivateAgent.loopback("http://host.docker.internal:11434"));
		assertFalse(PrivateAgent.loopback("not a url"));
		assertEquals("example.com", PrivateAgent.host("https://user:pass@Example.com:8443/a/b?key=s/secret#x"));
		assertNull(PrivateAgent.host("::nonsense::"));
	}

	@Test
	void ollamaIsReadFromTheModelsReport() {
		ACell report = Maps.of("providers", Vectors.of(
			Maps.of("provider", "anthropic", "installedModels", Vectors.empty()),
			Maps.of("provider", "ollama", "url", "http://localhost:11434", "ready", CVMBool.TRUE,
				"installedModels", Vectors.of("qwen3:8b", "llama3.2"))));
		PrivateAgent.Ollama ollama = PrivateAgent.Ollama.of(report);
		assertTrue(ollama.usable());
		assertEquals(List.of("qwen3:8b", "llama3.2"), ollama.models());

		ACell down = Maps.of("providers", Vectors.of(Maps.of("provider", "ollama", "url", "http://localhost:11434",
			"ready", CVMBool.FALSE, "installedModels", Vectors.empty())));
		assertFalse(PrivateAgent.Ollama.of(down).usable(), "not running");
		ACell empty = Maps.of("providers", Vectors.of(Maps.of("provider", "ollama", "url", "http://localhost:11434",
			"ready", CVMBool.TRUE, "installedModels", Vectors.empty())));
		assertFalse(PrivateAgent.Ollama.of(empty).usable(), "running, with no model");
		ACell elsewhere = Maps.of("providers", Vectors.of(Maps.of("provider", "ollama", "url", "http://gpu-box.lan:11434",
			"ready", CVMBool.TRUE, "installedModels", Vectors.of("qwen3:8b"))));
		assertFalse(PrivateAgent.Ollama.of(elsewhere).usable(), "Ollama on another computer is not private");
		assertFalse(PrivateAgent.Ollama.of(null).usable());
	}

	@Test
	@org.junit.jupiter.api.parallel.ResourceLock(value = "tau.model.PrivateAgent.ollamaUrl",
		mode = org.junit.jupiter.api.parallel.ResourceAccessMode.READ_WRITE)
	void ollamaIsJudgedAtTheAddressTheVenueUses() {
		try {
			PrivateAgent.useOllamaUrl("http://gpu-box.lan:11434");
			org.junit.jupiter.api.Assertions.assertFalse(PrivateAgent.localModel("v/models/ollama/qwen3:8b"),
				"Ollama set to another computer in the venue's config is not local");
			PrivateAgent.useOllamaUrl("http://127.0.0.1:11434");
			org.junit.jupiter.api.Assertions.assertTrue(PrivateAgent.localModel("v/models/ollama/qwen3:8b"));
		} finally {
			PrivateAgent.useOllamaUrl(null);
		}
	}
}
