/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/library/kind.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 * Skyr adds the same rules in French.
 */
package io.github.ajilis.skyr.core.ask

/**
 * What a question across meetings wants, by simple rules:
 * - [FIND]: where or what someone said: the best pieces of transcript;
 * - [ACROSS]: something gathered over many meetings (to-dos, decisions, a recap): each matching meeting's notes, which
 *   already sum it up;
 * - [OVERVIEW]: how a meeting went, or what to make of it: a judgement of the whole meeting, so its notes and its best
 *   moments, not loose pieces (retrieve treats it as find when nothing narrows the meetings).
 */
enum class Kind { FIND, ACROSS, OVERVIEW }

private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)

private val GATHER = re("\\b(?:action items?|to-?dos?|tasks|next steps|follow[- ]?ups?|decisions?|takeaways?)\\b")
private val ALL = re("\\b(?:all|every|each|across|any)\\b")
private val MINE = re("\\b(?:my|our)\\s+(?:open\\s+)?(?:action items?|to-?dos?|tasks|next steps|follow[- ]?ups?)\\b")
private val DECIDED = re("\\bwhat\\s+(?:did|have|has)\\s+(?:we|they|i|the team)\\s+(?:decide|decided|agree|agreed)\\b")
private val RECAP = re("\\b(?:summari[sz]e|sum up|recap|overview|catch me up|what happened)\\b")
// "what was standup about?": a meeting's subject, which its notes sum up; not someone's feelings or words
private const val FEELING = "worried|concerned|upset|unsure|sure|excited|nervous|happy|unhappy|mad|angry|curious|confused|talking|talked|saying|said|asking|asked|complaining|thinking|joking|arguing|mentioning|mentioned"
private val ABOUT = re("\\bwhat\\s+(?:was|were)\\s+(?:the\\s+|my\\s+|our\\s+|today'?s\\s+|this\\s+|that\\s+)?(?:\\p{L}[\\p{L}\\p{N}'-]*\\s+)?(?!(?:$FEELING)\\s)\\p{L}[\\p{L}\\p{N}'-]*\\s+about\\b")
private val WENT = re("\\bhow\\s+(?:did|do|does)\\b.*\\b(?:go|went)\\b|\\bhow\\s+(?:was|were)\\b|\\bwhat\\s+(?:did|do)\\s+\\p{L}+\\s+(?:think|make)\\s+of\\b|\\b(?:vibe|impression|gist)s?\\b")
private val MEETINGS = re("\\bmeetings\\b")

// French, on the folded question (no accents)
private val GATHER_FR = re("\\b(?:actions?|taches?|choses a faire|a faire|prochaines etapes|suites? a donner|decisions?|points? cles?|engagements?)\\b")
private val ALL_FR = re("\\b(?:tou(?:te)?s|chaque|l'ensemble)\\b")
private val MINE_FR = re("\\b(?:mes|nos)\\s+(?:actions|taches|choses a faire|prochaines etapes|engagements)\\b")
private val DECIDED_FR = re("\\b(?:qu'est-ce qu'|qu'|que)\\s*(?:on|nous|ils|elles|l'equipe)\\s+(?:a|avons|ont|avait|avions|avaient)\\s+(?:decide|convenu|valide|vote|acte|retenu)\\b|\\bquelles? (?:decisions?|ont ete les decisions)\\b")
private val RECAP_FR = re("\\b(?:resume[rz]?|resumes|recap(?:itule[rz]?)?|synthese|fais(?: moi)? le point|faire le point|qu'est-ce qui s'est passe|que s'est-il passe|ce qui s'est dit)\\b")
private val WENT_FR = re("\\bcomment\\s+(?:s'est|ca s'est|cela s'est|se sont)\\s+(?:passe|passee|passes|passees|deroule|deroulee|deroules|deroulees)\\b|\\bcomment\\s+(?:c'etait|etait)\\b|\\bqu'(?:a|ont)\\s+pense\\b|\\bqu'en\\s+(?:pense|pensent|a pense)\\b|\\b(?:ambiance|impressions?|ressenti)\\b")
private val ABOUT_FR = re("\\bde quoi\\s+(?:on a|a-t-on|avons-nous|ils ont|elles ont|il a ete|parlait|parle|traitait|etait-il)\\b|\\b(?:c'etait|etait)\\s+(?:a propos de|sur)\\s+quoi\\b|\\bquel(?:s|le|les)?\\s+(?:etait|etaient)\\s+(?:le|les)\\s+(?:sujets?|themes?|ordre du jour)\\b")
private val MEETINGS_FR = re("\\b(?:reunions|rendez-vous|entretiens|appels|visios)\\b")

fun questionKind(question: String, filters: Filters): Kind {
    val q = fold(question)
    val dated = filters.from != null
    if (MINE.containsMatchIn(q) || DECIDED.containsMatchIn(q) || MINE_FR.containsMatchIn(q) || DECIDED_FR.containsMatchIn(q)) return Kind.ACROSS
    val gather = GATHER.containsMatchIn(q) || GATHER_FR.containsMatchIn(q)
    if (gather && (ALL.containsMatchIn(q) || ALL_FR.containsMatchIn(q) || dated)) return Kind.ACROSS
    val whole = RECAP.containsMatchIn(q) || WENT.containsMatchIn(q) || ABOUT.containsMatchIn(q) ||
        RECAP_FR.containsMatchIn(q) || WENT_FR.containsMatchIn(q) || ABOUT_FR.containsMatchIn(q)
    if (whole && (dated || MEETINGS.containsMatchIn(q) || MEETINGS_FR.containsMatchIn(q))) return Kind.ACROSS
    if (whole) return Kind.OVERVIEW
    return Kind.FIND
}
