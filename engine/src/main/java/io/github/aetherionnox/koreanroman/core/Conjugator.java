package io.github.aetherionnox.koreanroman.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class Conjugator {
    public enum Style {
        CASUAL("해体"), POLITE("해요体"), FORMAL("합쇼体"), PLAIN("해라体"), HAGE("하게体"), HAO("하오体"),
        HASOSEO("하소서体");
        public final String label;
        Style(String label) { this.label = label; }
    }
    public record Form(String label, String text) {}
    private enum Pattern { REGULAR, D, B, B_WA, S, REU, REO, H }

    private Conjugator() {}

    public static boolean supports(String lemma, String pos) {
        if (lemma.length() < 2 || !lemma.endsWith("다")
                || !lemma.substring(0, lemma.length() - 1).chars().allMatch(Hangul::isSyllable)) return false;
        pos = normalizedPos(pos);
        return isVerb(pos) || pos.endsWith("형용사") || pos.equals("VA") || pos.equals("XSA")
                || pos.equals("지정사") || (lemma.equals("이다") && pos.equals("조사"))
                || pos.equals("VCP") || pos.equals("VCN");
    }

    private static boolean isVerb(String pos) {
        return pos.endsWith("동사") || pos.equals("VV") || pos.equals("VX") || pos.equals("XSV");
    }

    private static String normalizedPos(String pos) {
        return switch (pos.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "verb", "동사", "動詞", "动词", "vv", "xsv", "보조동사", "auxiliary verb", "補助動詞", "补助动词" -> "VV";
            case "adjective", "형용사", "形容詞", "形容词", "va", "xsa", "보조형용사", "auxiliary adjective", "補助形容詞", "补助形容词" -> "VA";
            case "vx", "vcp", "vcn" -> pos.trim().toUpperCase(java.util.Locale.ROOT);
            default -> pos.trim();
        };
    }

    public static List<Form> forms(String lemma, String pos, List<String> attested,
                                   Style style, boolean honorific) {
        List<Form> forms = new ArrayList<>();
        if (!supports(lemma, pos)) return forms;
        pos = normalizedPos(pos);
        boolean verb = isVerb(pos);
        boolean copula = lemma.equals("이다") && !verb;
        boolean negativeCopula = lemma.equals("아니다");
        String bare = lemma.substring(0, lemma.length() - 1);
        Pattern pattern = classify(bare, attested);
        String honorStem = honorific ? honorificStem(bare, pattern) : bare;
        Pattern applied = honorific ? Pattern.REGULAR : pattern;
        String ae = ae(honorStem, applied);
        if (!honorific) {
            if (copula || negativeCopula) ae = bare + "어";
            else ae = preferredVowelForm(ae, bare, attested);
        }
        String past = past(ae);
        if (!honorific && copula) past = "이었";
        if (!honorific && negativeCopula) past = "아니었";

        add(forms, "基本形", lemma);
        boolean existence = lemma.endsWith("있다") || lemma.endsWith("없다");
        String present = style == Style.PLAIN ? plainPresent(honorStem, verb && !existence)
                : finite(honorStem, ae, style);
        if (!honorific && style == Style.POLITE && (copula || negativeCopula)) present = bare + "에요";
        if (!honorific && style == Style.CASUAL && (copula || negativeCopula)) present = bare + "야";
        if (honorific && style == Style.POLITE) present = Hangul.withoutLast(honorStem) + "세요";
        add(forms, "现在形", present);
        addQuestions(forms, "疑问形", honorStem, applied, verb || existence, present, style);
        addExclamations(forms, honorStem, verb || existence, style);
        String pastForm = finite(past, past + "어", style);
        add(forms, "过去形", pastForm);
        String remotePast = past + "었";
        add(forms, "过去完成形", finite(remotePast, remotePast + "어", style));
        addQuestions(forms, "过去疑问形", past, Pattern.REGULAR, true, pastForm, style);
        if (copula) {
            String negativeStem = honorific ? "아니시" : "아니";
            String negative = switch (style) {
                case FORMAL -> "아닙니다";
                case POLITE -> "아니에요";
                case CASUAL -> "아니야";
                case PLAIN -> "아니다";
                case HAGE -> "아니네";
                case HAO -> "아니오";
                case HASOSEO -> "아니나이다";
            };
            String negativeForm = honorific ? finite(negativeStem, "아니셔", style) : negative;
            add(forms, "否定形", negativeForm);
            addQuestions(forms, "否定疑问形", negativeStem, Pattern.REGULAR, false, negativeForm, style);
            String negativePast = honorific ? "아니셨" : "아니었";
            String negativePastForm = finite(negativePast, negativePast + "어", style);
            add(forms, "过去否定形", negativePastForm);
            addQuestions(forms, "过去否定疑问形", negativePast, Pattern.REGULAR, true, negativePastForm, style);
        } else {
            String negative = honorStem + "지 않";
            String pastNegative = honorStem + "지 않았";
            String negativeForm = style == Style.PLAIN && verb && !existence ? negative + "는다"
                    : finite(negative, negative + "아", style);
            add(forms, "否定形", negativeForm);
            addQuestions(forms, "否定疑问形", negative, Pattern.REGULAR, verb, negativeForm, style);
            String negativePastForm = finite(pastNegative, pastNegative + "어", style);
            add(forms, "过去否定形", negativePastForm);
            addQuestions(forms, "过去否定疑问形", pastNegative, Pattern.REGULAR, true, negativePastForm, style);
        }
        add(forms, "连接形 · -고", honorStem + "고");
        add(forms, "连接形 · -아서/-어서", ae + "서");
        String vowelStem = beforeEu(honorStem, applied);
        add(forms, "条件形", vowelStem + (takesEu(honorStem, applied) ? "으면" : "면"));
        add(forms, "连接形 · -지만", honorStem + "지만");
        add(forms, "连接形 · -(으)니까", (Hangul.finalLetter(honorStem) == 'ㄹ' ? dropL(vowelStem) : vowelStem) + (takesEu(honorStem, applied) ? "으니까" : "니까"));
        add(forms, "连接形 · -는데/-(으)ㄴ데", (verb || existence ? dropL(honorStem) + "는" : adnominal(honorStem, applied, 'ㄴ')) + "데");
        add(forms, "连接形 · -(으)면서", vowelStem + (takesEu(honorStem, applied) ? "으면서" : "면서"));
        add(forms, "连接形 · -거나", honorStem + "거나");
        add(forms, "连接形 · -도록", honorStem + "도록");
        if (verb && !existence) add(forms, "连接形 · -(으)려고", vowelStem + (takesEu(honorStem, applied) ? "으려고" : "려고"));

        if (verb && !existence && !ends(bare, "모르", "알")) add(forms, "进行形", honorStem + "고 있다");
        add(forms, "可能形", adnominal(honorStem, applied, 'ㄹ') + " 수 있다");
        add(forms, "不可能形", adnominal(honorStem, applied, 'ㄹ') + " 수 없다");
        add(forms, "义务形", ae + "야 하다");
        if (verb && !existence) {
            add(forms, "希望形", honorStem + "고 싶다");
            add(forms, "尝试形", ae + " 보다");
            add(forms, "经验形", ae + " 본 적이 있다");
            add(forms, "不能形", honorStem + "지 못하다");
            if (!ends(bare, "모르", "알")) add(forms, "过去进行形", honorStem + "고 있었다");
        }
        if (!copula && !negativeCopula) add(forms, "短否定形", "안 " + present);
        if (style == Style.PLAIN || style == Style.CASUAL) add(forms, "回想形", honorStem + "더라");
        String quote = copula && !honorific ? "이라고" : plainPresent(honorStem, verb && !existence) + "고";
        add(forms, "间接引语 · 陈述", quote);
        add(forms, "间接引语 · 疑问", dropL(honorStem) + (verb || existence ? "느냐고" : "냐고"));
        if (verb && !existence) {
            add(forms, "间接引语 · 命令", vowelStem + (takesEu(honorStem, applied) ? "으라고" : "라고"));
            add(forms, "间接引语 · 共动", honorStem + "자고");
        }
        String presentAdnominal = verb || existence ? dropL(honorStem) + "는" : adnominal(honorStem, applied, 'ㄴ');
        add(forms, "定语形 · 现在", presentAdnominal);
        add(forms, "定语形 · 过去", verb ? adnominal(honorStem, applied, 'ㄴ') : past + "던");
        if (verb) add(forms, "定语形 · 回顾", past + "던");
        add(forms, "定语形 · 回想", honorStem + "던");
        add(forms, "定语形 · 将来", adnominal(honorStem, applied, 'ㄹ'));
        add(forms, "名词化 · -기", honorStem + "기");
        add(forms, "名词化 · -(으)ㅁ", nominalM(honorStem, applied));

        if (style == Style.HASOSEO && !verb && !copula && !negativeCopula) {
            add(forms, "祈愿形", hasoseoRequest(honorStem, vowelStem, applied));
        }
        if (verb) {
            String commandStem = honorific ? honorStem : honorificStem(bare, pattern);
            String imperative = switch (style) {
                case FORMAL -> Hangul.replaceLast(commandStem,
                        Hangul.withCoda(Hangul.last(commandStem), 'ㅂ')) + "시오";
                case POLITE -> Hangul.withoutLast(commandStem) + "세요";
                case CASUAL -> ae;
                case PLAIN -> ae + "라";
                case HAGE -> honorStem + "게";
                case HAO -> finite(honorStem, ae, Style.HAO);
                case HASOSEO -> hasoseoRequest(honorStem, vowelStem, applied);
            };
            add(forms, "命令形", imperative);
            String proposal = switch (style) {
                case CASUAL -> ae;
                case PLAIN -> honorStem + "자";
                case POLITE -> honorStem + "지요";
                case HAGE -> takesEu(honorStem, applied) ? vowelStem + "으세" : dropL(honorStem) + "세";
                case HASOSEO -> takesEu(honorStem, applied)
                        ? vowelStem + "으사이다" : dropL(vowelStem) + "사이다";
                case FORMAL -> Hangul.replaceLast(commandStem, Hangul.withCoda(Hangul.last(commandStem), 'ㅂ')) + "시다";
                case HAO -> takesEu(honorStem, applied) ? vowelStem + "읍시다"
                        : Hangul.replaceLast(dropL(vowelStem),
                                Hangul.withCoda(Hangul.last(dropL(vowelStem)), 'ㅂ')) + "시다";
            };
            add(forms, "共动形", proposal);
            if (style == Style.CASUAL) add(forms, "共动形 · -지", honorStem + "지");
            if (style == Style.POLITE) add(forms, "共动形 · -아요/-어요", present);
            String prohibitive = switch (style) {
                case CASUAL -> "마";
                case POLITE -> "마세요";
                case FORMAL -> "마십시오";
                case PLAIN -> "마라";
                case HAGE -> "말게";
                case HAO -> "마오";
                case HASOSEO -> "마소서";
            };
            add(forms, "禁止形", honorStem + "지 " + prohibitive);
            String passive = switch (lemma) {
                case "읽다" -> "읽히다";
                case "듣다" -> "들리다";
                case "쓰다" -> "쓰이다";
                default -> "";
            };
            if (!passive.isEmpty()) add(forms, "被动形", passive);
            switch (lemma) {
                case "읽다" -> add(forms, "使役形 · 派生", "읽히다");
                case "살다" -> add(forms, "使役形 · 派生", "살리다");
                default -> { }
            }
        }
        if (!copula && !negativeCopula) add(forms, "使役形 · -게 하다", honorStem + "게 하다");
        String future = switch (style) {
            case CASUAL -> "거야";
            case POLITE -> "거예요";
            case FORMAL -> "겁니다";
            case PLAIN -> "것이다";
            case HAGE -> "것이네";
            case HAO -> "것이오";
            case HASOSEO -> "것이옵나이다";
        };
        String futurePrefix = adnominal(honorStem, applied, 'ㄹ') + " ";
        add(forms, "将来形 · -(으)ㄹ 것이다", futurePrefix + future);
        String futureQuestion = switch (style) {
            case CASUAL -> "거야";
            case POLITE -> "거예요";
            case FORMAL -> "겁니까";
            case PLAIN -> "것이냐";
            case HAGE -> "것인가";
            case HAO -> "것이오";
            case HASOSEO -> "것이옵나이까";
        };
        add(forms, "将来疑问形", futurePrefix + futureQuestion);
        if (style == Style.POLITE) add(forms, "将来疑问形 · -ㄴ가요", futurePrefix + "건가요");
        String guess = honorStem + "겠";
        String guessForm = finite(guess, guess + "어", style);
        add(forms, "推测／意志形", guessForm);
        addQuestions(forms, "推测疑问形", guess, Pattern.REGULAR, true, guessForm, style);
        return forms;
    }

    // Surface forms deliberately exclude punctuation: the reverse index consumes text().
    private static void addQuestions(List<Form> forms, String label, String stem, Pattern pattern,
                                     boolean verbal, String statement, Style style) {
        switch (style) {
            case CASUAL, HAO -> add(forms, label, statement);
            case POLITE -> {
                add(forms, label, statement);
                if (verbal) add(forms, label + " · -나요", dropL(stem) + "나요");
                else add(forms, label + " · -(으)ㄴ가요", adnominal(stem, pattern, 'ㄴ') + "가요");
            }
            case FORMAL -> {
                String base = dropL(stem);
                add(forms, label, Hangul.finalLetter(base) == ' '
                        ? Hangul.replaceLast(base, Hangul.withCoda(Hangul.last(base), 'ㅂ')) + "니까"
                        : stem + "습니까");
            }
            case PLAIN -> {
                String base = dropL(stem);
                String eu = beforeEu(stem, pattern);
                String traditional = verbal ? base + "느냐" :
                        (takesEu(stem, pattern) ? eu + "으냐" : dropL(eu) + "냐");
                add(forms, label, traditional);
                if (!traditional.equals(base + "냐")) add(forms, label + " · -냐", base + "냐");
                add(forms, label + " · -니", base + "니");
            }
            case HAGE -> {
                add(forms, label, (verbal ? dropL(stem) + "는" : adnominal(stem, pattern, 'ㄴ')) + "가");
                if (verbal) add(forms, label + " · -나", dropL(stem) + "나");
            }
            case HASOSEO -> add(forms, label, dropL(stem) + "나이까");
        }
    }

    private static void addExclamations(List<Form> forms, String stem, boolean verbal, Style style) {
        String base = verbal ? dropL(stem) + "는" : stem;
        switch (style) {
            case CASUAL -> { add(forms, "感叹形", base + "군"); add(forms, "感叹形 · -네", dropL(stem) + "네"); }
            case POLITE -> { add(forms, "感叹形", base + "군요"); add(forms, "感叹形 · -네요", dropL(stem) + "네요"); }
            case PLAIN -> add(forms, "感叹形", base + "구나");
            case HAGE -> add(forms, "感叹形", base + "구먼");
            case HAO -> add(forms, "感叹形", base + "구려");
            default -> { } // No productive dedicated ending is assumed.
        }
    }

    private static void add(List<Form> forms, String label, String value) { forms.add(new Form(label, value)); }

    private static String hasoseoRequest(String stem, String vowelStem, Pattern pattern) {
        return takesEu(stem, pattern) ? vowelStem + "으소서" : dropL(vowelStem) + "소서";
    }

    private static String preferredVowelForm(String predicted, String stem, List<String> attested) {
        if (attested.contains(predicted)) return predicted;
        if (stem.endsWith("하") && attested.contains(stem + "여")) return predicted; // The natural contraction.
        for (Pattern candidate : Pattern.values()) {
            String form = ae(stem, candidate);
            if (attested.contains(form)) return form;
        }
        return predicted;
    }

    private static Pattern classify(String stem, List<String> attested) {
        char finalLetter = Hangul.finalLetter(stem);
        if (finalLetter == 'ㄷ') {
            return choose(stem, attested, Pattern.D, ends(stem, "듣", "걷", "묻", "싣", "깨닫", "일컫"));
        }
        if (finalLetter == 'ㅂ') {
            Pattern candidate = ends(stem, "돕", "곱") ? Pattern.B_WA : Pattern.B;
            return choose(stem, attested, candidate, ends(stem, "돕", "곱", "갑", "겁", "굽", "깝", "눕",
                    "덥", "렵", "롭", "맙", "볍", "섭", "쉽", "엽", "웁", "줍", "춥", "답", "스럽", "립")
                    && !ends(stem, "입", "잡", "좁", "뽑", "씹", "접", "업", "곱씹"));
        }
        if (finalLetter == 'ㅅ') {
            return choose(stem, attested, Pattern.S, ends(stem, "짓", "낫", "잇", "붓", "긋", "젓"));
        }
        if (finalLetter == 'ㅎ') {
            return choose(stem, attested, Pattern.H, ends(stem, "렇", "떻", "랗", "맣", "얗", "빨갛", "동그랗"));
        }
        if (stem.endsWith("르") && stem.length() > 1) {
            if (attested.contains(ae(stem, Pattern.REGULAR))) return Pattern.REGULAR;
            if (attested.contains(ae(stem, Pattern.REO)) || ends(stem, "푸르", "누르") && !attested.contains(ae(stem, Pattern.REU)))
                return Pattern.REO;
            if (attested.contains(ae(stem, Pattern.REU))) return Pattern.REU;
            return ends(stem, "따르", "들르", "치르") ? Pattern.REGULAR : Pattern.REU;
        }
        return Pattern.REGULAR;
    }

    private static Pattern choose(String stem, List<String> forms, Pattern irregular, boolean guessed) {
        if (forms.contains(ae(stem, irregular)) || forms.contains(beforeEu(stem, irregular)
                + (takesEu(stem, irregular) ? "으니" : "니"))) return irregular;
        if (forms.contains(ae(stem, Pattern.REGULAR)) || forms.contains(stem + "으니")) return Pattern.REGULAR;
        return guessed ? irregular : Pattern.REGULAR;
    }

    private static boolean ends(String text, String... endings) {
        return Arrays.stream(endings).anyMatch(text::endsWith);
    }

    private static String finite(String stem, String ae, Style style) {
        if (style == Style.PLAIN) return stem + "다";
        if (style == Style.CASUAL) return ae;
        if (style == Style.POLITE) return ae + "요";
        if (style == Style.HAGE) return dropL(stem) + "네";
        if (style == Style.HASOSEO) return dropL(stem) + "나이다";
        char tail = Hangul.finalLetter(stem);
        if (style == Style.HAO) return tail == ' ' || tail == 'ㄹ' ? dropL(stem) + "오" : stem + "소";
        if (tail != ' ' && tail != 'ㄹ') return stem + "습니다";
        return Hangul.replaceLast(stem, Hangul.withCoda(Hangul.last(stem), 'ㅂ')) + "니다";
    }

    private static String plainPresent(String stem, boolean verb) {
        if (!verb) return stem + "다";
        String base = dropL(stem);
        return Hangul.finalLetter(base) == ' '
                ? Hangul.replaceLast(base, Hangul.withCoda(Hangul.last(base), 'ㄴ')) + "다"
                : base + "는다";
    }

    private static String nominalM(String stem, Pattern pattern) {
        String base = beforeEu(stem, pattern);
        char coda = Hangul.finalLetter(base);
        if (Hangul.finalLetter(stem) == 'ㄹ')
            return Hangul.replaceLast(base, Hangul.withCoda(Hangul.last(base), 'ㄻ'));
        if (coda == ' ' && pattern != Pattern.S)
            return Hangul.replaceLast(base, Hangul.withCoda(Hangul.last(base), 'ㅁ'));
        return base + "음";
    }

    private static String honorificStem(String stem, Pattern pattern) {
        String transformed = beforeEu(stem, pattern);
        if (Hangul.finalLetter(stem) == 'ㄹ') transformed = dropL(transformed);
        return transformed + (takesEu(stem, pattern) ? "으시" : "시");
    }

    private static String dropL(String stem) {
        return Hangul.finalLetter(stem) == 'ㄹ'
                ? Hangul.replaceLast(stem, Hangul.withCoda(Hangul.last(stem), ' ')) : stem;
    }

    private static boolean takesEu(String stem, Pattern pattern) {
        if (pattern == Pattern.B || pattern == Pattern.B_WA || pattern == Pattern.H) return false;
        char tail = Hangul.finalLetter(stem);
        return tail != ' ' && tail != 'ㄹ';
    }

    private static String beforeEu(String stem, Pattern pattern) {
        char last = Hangul.last(stem);
        return switch (pattern) {
            case B, B_WA -> Hangul.replaceLast(stem, Hangul.withCoda(last, ' ')) + "우";
            case D -> Hangul.replaceLast(stem, Hangul.withCoda(last, 'ㄹ'));
            case S, H -> Hangul.replaceLast(stem, Hangul.withCoda(last, ' '));
            default -> stem;
        };
    }

    private static String adnominal(String stem, Pattern pattern, char ending) {
        String base = beforeEu(stem, pattern);
        char coda = Hangul.finalLetter(base);
        if (Hangul.finalLetter(stem) == 'ㄹ' || coda == ' ' && pattern != Pattern.S)
            return Hangul.replaceLast(base, Hangul.withCoda(Hangul.last(base), ending));
        return base + (ending == 'ㄴ' ? "은" : "을");
    }

    private static boolean bright(char vowel) { return vowel == 'ㅏ' || vowel == 'ㅗ'; }

    private static String ae(String stem, Pattern pattern) {
        char last = Hangul.last(stem);
        char vowel = Hangul.VOWELS.charAt(Hangul.vowel(last));
        char finalLetter = Hangul.finalLetter(stem);
        String prefix = Hangul.withoutLast(stem);
        String ending = bright(vowel) ? "아" : "어";
        switch (pattern) {
            case D:
                return Hangul.replaceLast(stem, Hangul.withCoda(last, 'ㄹ')) + ending;
            case B:
                return Hangul.replaceLast(stem, Hangul.withCoda(last, ' ')) + "워";
            case B_WA:
                return Hangul.replaceLast(stem, Hangul.withCoda(last, ' ')) + "와";
            case S:
                return Hangul.replaceLast(stem, Hangul.withCoda(last, ' ')) + ending;
            case H:
                if (finalLetter == 'ㅎ') {
                    if (last == '떻') return prefix + "때";
                    char merged = (vowel == 'ㅑ') ? 'ㅒ' : (vowel == 'ㅕ') ? 'ㅖ' : 'ㅐ';
                    return prefix + Hangul.withVowel(Hangul.withCoda(last, ' '), merged);
                }
                break;
            case REU:
                if (last == '르' && !prefix.isEmpty()) {
                    char previous = Hangul.last(prefix);
                    char previousVowel = Hangul.VOWELS.charAt(Hangul.vowel(previous));
                    if (Hangul.coda(previous) == 0)
                        return Hangul.replaceLast(prefix, Hangul.withCoda(previous, 'ㄹ'))
                                + (bright(previousVowel) ? "라" : "러");
                }
                break;
            case REO:
                if (last == '르') return stem + "러";
                break;
            default: break;
        }
        if (finalLetter != ' ') return stem + ending;
        if (last == '하') return prefix + "해";
        if (last == '되') return prefix + "돼";
        if (last == '푸') return prefix + "퍼";
        if (last == '시') return prefix + "셔";
        char contraction = switch (vowel) {
            case 'ㅏ', 'ㅓ', 'ㅐ', 'ㅔ', 'ㅕ', 'ㅘ', 'ㅙ', 'ㅝ', 'ㅞ' -> vowel;
            case 'ㅗ' -> 'ㅘ';
            case 'ㅜ' -> 'ㅝ';
            case 'ㅣ' -> 'ㅕ';
            case 'ㅡ' -> !prefix.isEmpty() && bright(Hangul.VOWELS.charAt(Hangul.vowel(Hangul.last(prefix))))
                    ? 'ㅏ' : 'ㅓ';
            default -> 0;
        };
        return contraction == 0 ? stem + ending : prefix + Hangul.withVowel(last, contraction);
    }

    private static String past(String ae) {
        return Hangul.replaceLast(ae, Hangul.withCoda(Hangul.last(ae), 'ㅆ'));
    }
}
