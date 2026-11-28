package tau;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;

/**
 * The skill-feedback backlog as Settings → Skill feedback shows it: the
 * records {@code v/ops/tau/report-skill-feedback} appends under the
 * principal's {@code w/skill-feedback/<id>}, and the {@code status} and
 * {@code resolution} the improvement loop adds when it closes one
 * ({@code docs/SELF_IMPROVEMENT.md}). Reading it is a plain read of the
 * workspace value; nothing here writes.
 */
public final class SkillFeedback {

	/** The workspace key the records sit under. */
	public static final AString KEY = Strings.intern("skill-feedback");

	private SkillFeedback() {
	}

	/**
	 * One record. {@code created} is epoch millis, 0 when absent; every other
	 * field is null when the record does not say.
	 */
	public record Entry(String id, long created, String category, String summary, String details,
			String failedAction, String error, String agentId, String sessionId, String reporter, String status,
			String resolution) {

		/** Whether it is still open: nobody has given it a status. */
		public boolean open() {
			return status == null;
		}

		/** The record as Markdown, for pasting into an issue. */
		public String markdown() {
			StringBuilder s = new StringBuilder("### ").append(summary == null ? id : summary).append("\n\n");
			line(s, "Category", category);
			line(s, "Reported", (created > 0) ? java.time.Instant.ofEpochMilli(created).toString() : null);
			line(s, "Agent", agentId);
			line(s, "Session", sessionId);
			line(s, "Failed action", failedAction);
			line(s, "Status", status);
			line(s, "Resolution", resolution);
			line(s, "Id", id);
			if (details != null) s.append("\n").append(details).append("\n");
			if (error != null) s.append("\n```\n").append(error).append("\n```\n");
			return s.toString();
		}

		private static void line(StringBuilder s, String label, String value) {
			if (value != null) s.append("- **").append(label).append(":** ").append(value).append("\n");
		}
	}

	/**
	 * The records in a workspace value ({@code w}), open ones first, newest
	 * first within each; empty when there are none or the value is not a map.
	 */
	public static List<Entry> of(ACell workspace) {
		List<Entry> entries = new ArrayList<>();
		if (!(RT.getIn(workspace, KEY) instanceof AMap<?, ?> records)) return entries;
		for (Map.Entry<?, ?> e : records.entrySet()) {
			if (!(e.getValue() instanceof AMap<?, ?> r)) continue;
			@SuppressWarnings("unchecked")
			AMap<AString, ACell> record = (AMap<AString, ACell>) r;
			entries.add(new Entry(String.valueOf(e.getKey()), millis(record.get(Strings.create("created"))),
				str(record, "category"), str(record, "summary"), str(record, "details"), str(record, "failedAction"),
				str(record, "error"), str(record, "agentId"), str(record, "sessionId"), str(record, "reporter"),
				str(record, "status"), str(record, "resolution")));
		}
		entries.sort(Comparator.comparing((Entry x) -> !x.open()).thenComparing(Entry::created, Comparator.reverseOrder()));
		return entries;
	}

	private static String str(AMap<AString, ACell> record, String key) {
		ACell c = record.get(Strings.create(key));
		return (c == null) ? null : RT.str(c).toString();
	}

	private static long millis(ACell c) {
		return (c instanceof CVMLong l) ? l.longValue() : 0;
	}
}
