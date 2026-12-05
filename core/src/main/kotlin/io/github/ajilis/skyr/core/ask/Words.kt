/*
 * Search words. The idea of Yogurt's wordsOf (app/src/main/library/retrieve.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55, Copyright (c) 2026 Frigade, MIT License, see NOTICE.md), with French
 * words beside the English ones, accents folded (Yogurt's SQLite index removes them too) and plurals matched.
 */
package io.github.ajilis.skyr.core.ask

import java.text.Normalizer
import java.util.Locale

private val MARKS = Regex("\\p{Mn}+")
private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

/** lower case without accents: "Réunion" and "reunion" are one word to search */
fun fold(s: String): String = MARKS.replace(Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD), "").replace('’', '\'')

/** the words of a text, folded, in order */
fun tokensOf(s: String): List<String> = fold(s).split(SPLIT).filter { it.isNotEmpty() }

/** a word and its plural are one: "budgets" finds "budget", "travaux" finds "travau…" both ways */
fun stem(w: String): String = if (w.length > 3 && (w.endsWith('s') || w.endsWith('x'))) w.dropLast(1) else w

/** words that say nothing about what to find, in English (Yogurt's list) and in French; folded */
val STOP: Set<String> = (
    // English, as Yogurt has them
    "what when where which while who whom whose why how did does doing done the and for about say said says tell told was were are is that this these those with from have has had having our ours my mine you your yours they them their there here been being will would could should can may might any all some also into just like then than out get got its his her hers she him one two from please give show list want need know meeting meetings call calls talk talked talking mention mentioned think thought anything something everything really very much many more most other others same such only own over under again further once " +
        "did not yes went going goes gone felt feel " +
        // French
        "les des une est sont ete etre avoir ont avait avaient qui que quoi quel quelle quels quelles dans pour par sur avec sans sous chez entre vers mais donc car pas plus moins tout tous toute toutes cette ces cet son ses leur leurs nos notre votre vos mon mes ton tes elle elles ils nous vous lui eux aux comment quand pourquoi combien fait faire dit dire dits parle parles parlait parler reunion reunions rendez vous appel appels entretien entretiens visio aussi alors comme tres bien peu beaucoup encore deja ici avez avons eu etait seront sera serait peut pouvez quelque chose choses rien savoir sais sait veux voudrais montre montrer donne donner liste lister retrouve retrouver cherche chercher passe pense pensait pensent avis ceux celle celles celui cela ceci quoi oui non"
    ).split(' ').filter { it.isNotEmpty() }.map(::fold).toSet()

/** the words of a question worth searching for: three letters or more, not in [STOP], folded and stemmed, each once */
fun wordsOf(q: String): List<String> = tokensOf(q).filter { it.length > 2 && it !in STOP }.map(::stem).distinct()
