package dareka.common.regex;

import java.util.Stack;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dareka.common.Pair;
import dareka.common.Logger;

public class NestMatcher extends JavaMatcher {
	private static final Pattern DOLLAR_ZERO_PATTERN =
			Pattern.compile("(?<!\\\\)(?:(?:\\\\\\\\)*)\\$0(?!\\d)");
	CharSequence content;
	Matcher t = null;
	Matcher c = null;
	Pattern conPattern = null;
	private int[] startStack = new int[16];
	private int[] endStack = new int[16];
	
	int last = 0, matchStart = 0;
	
	NestMatcher(NestPattern np, CharSequence input) {
		t = np.tagPattern.matcher(input);
		c = np.conPattern.matcher(input);
		conPattern = np.conPattern;
		content = input;
	}

	@Override
	public boolean find() {
		int depth = 0;
		while(t.find()) {
			if (t.group(1) != null) {
				// 開始タグ
				if (depth == startStack.length) {
					int newCap = startStack.length * 2;
					startStack = java.util.Arrays.copyOf(startStack, newCap);
					endStack = java.util.Arrays.copyOf(endStack, newCap);
				}
				startStack[depth] = t.start();
				endStack[depth] = t.end();
				depth++;
			} else {
				// 終了タグ
				if (depth > 0) {
					depth--;
					matchStart = startStack[depth];
					c.region(endStack[depth], t.start());
					if (c.find()) {
						t.region(t.end(), t.regionEnd());
						return true;
					}
				}
			}
		}
		
		return false;
	}

	@Override
	public CharSequence group() {
//返す範囲を$NESTで指定したタグまで含めるように
//		return content.subSequence(c.regionStart(), c.regionEnd());
		return content.subSequence(matchStart, t.regionStart());
	}

	@Override
	public void appendReplacement(StringBuffer sb, String replacement) {
		sb.append(content.subSequence(last, matchStart));
// $0は特別なので先に置換
// Replaceの特殊文字を2回エスケープする(今回ともう一度置換するため)
		if (replacement.indexOf("$0") >= 0) {
			replacement = DOLLAR_ZERO_PATTERN.matcher(replacement).replaceAll(
					Matcher.quoteReplacement(Matcher.quoteReplacement(
							content.subSequence(matchStart, t.regionStart()).toString())));
		}

// そのままreplaceFirstすると、ページ全体が返ってくる
// →マッチした部分のみを置換して取得するメソッドが無いので、
// マッチした部分のみのStringにもう一度マッチさせる
// マッチングの先頭/最後に先読み/後読みがあると当然マッチしなくなるので、
// 前後に".*"を置くなどして対処が必要だが、
// Matches()ではなくfind()なので、うかつな正規表現を入れると激重になる
// "^$" などの境界条件を入れるといい
		String rep = c.group();
		Matcher m = conPattern.matcher(rep);
		if (m.find()) {
			StringBuilder tmp = new StringBuilder(rep.length() + replacement.length());
			m.appendReplacement(tmp, replacement);
			m.appendTail(tmp);
			sb.append(tmp);
		} else {
			Logger.info("$NEST matching Error.");
			sb.append(rep);
		}
		last = t.regionStart();
	}

	@Override
	public void appendTail(StringBuffer sb) {
		sb.append(content.subSequence(last, content.length()));
	}
}
