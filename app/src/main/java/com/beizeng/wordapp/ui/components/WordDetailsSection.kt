package com.beizeng.wordapp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SlowMotionVideo
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.model.AppSettings
import com.beizeng.wordapp.model.PronunciationEntry
import com.beizeng.wordapp.model.WordCard
import com.beizeng.wordapp.ui.theme.WordAppTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneticPillsRow(
    card: WordCard,
    speechEngine: SpeechEngine,
    speechLang: String,
    activePronIndex: Int? = null,
    showSlowButton: Boolean = true,
    centered: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val palette = WordAppTheme.palette
    val prons = remember(card.id, card.pronunciations, card.phonetic) {
        card.effectivePronunciations()
    }

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (centered) Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (prons.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.learnSoft,
                border = BorderStroke(1.dp, palette.learn.copy(alpha = 0.25f)),
                modifier = Modifier.clickable { speechEngine.speakPronunciation(card.word, null, slow = false) },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeUp,
                        contentDescription = "朗读",
                        tint = palette.learn,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "发音",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.learn,
                    )
                }
            }
        } else {
            prons.forEachIndexed { idx, pron ->
                val isActive = activePronIndex == idx
                val ipa = pron.displayIpa(speechLang)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isActive) palette.learn else palette.surfaceSubtle,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isActive) palette.learn else palette.border,
                    ),
                    modifier = Modifier.clickable {
                        speechEngine.speakPronunciation(card.word, pron, slow = false)
                    },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VolumeUp,
                            contentDescription = "朗读该读音",
                            tint = if (isActive) Color.White else palette.learn,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        if (!pron.pos.isNullOrBlank()) {
                            Text(
                                text = pron.pos,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (isActive) Color.White else palette.review,
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            text = ipa.ifBlank { card.word },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isActive) Color.White else palette.text,
                        )
                    }
                }
            }
        }

        if (showSlowButton) {
            val firstPron = prons.firstOrNull()
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.surfaceSubtle,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.clickable {
                    speechEngine.speakPronunciation(card.word, firstPron, slow = true)
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SlowMotionVideo,
                        contentDescription = "慢速朗读",
                        tint = palette.muted,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "慢读",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.muted,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordDetailsSection(
    card: WordCard,
    settings: AppSettings,
    speechEngine: SpeechEngine,
    allWords: List<WordCard> = emptyList(),
    onSelectRelatedWord: ((WordCard) -> Unit)? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = WordAppTheme.palette
    var hideExampleZh by remember(card.id, settings.hideExampleZhByDefault) {
        mutableStateOf(settings.hideExampleZhByDefault)
    }

    val highlightTerms = remember(card.id, card.word, card.wordForms) {
        buildList {
            add(card.word)
            card.wordForms.forEach { wf ->
                wf.form.split('/', ',', ';').map { it.trim() }.filter { it.length >= 2 }.forEach { add(it) }
            }
        }.distinctBy { it.lowercase() }.sortedByDescending { it.length }
    }

    val examples = remember(card.id, card.examples, card.example) { card.effectiveExamples() }
    val wordLookup = remember(allWords) { allWords.associateBy { it.word.lowercase() } }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        // Core Definitions
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (settings.showChineseFirst) {
                Text(
                    text = card.meaning,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.text,
                    fontWeight = FontWeight.SemiBold,
                )
                if (card.englishMeaning.isNotBlank()) {
                    Text(
                        text = card.englishMeaning,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted,
                        fontStyle = FontStyle.Italic,
                    )
                }
            } else {
                if (card.englishMeaning.isNotBlank()) {
                    Text(
                        text = card.englishMeaning,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text,
                        fontStyle = FontStyle.Italic,
                    )
                }
                Text(
                    text = card.meaning,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (card.englishMeaning.isNotBlank()) palette.muted else palette.text,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // Personal Note
        if (card.note.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.warnSoft,
                border = BorderStroke(1.dp, palette.warn.copy(alpha = 0.28f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = "笔记",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.warn,
                    )
                    Text(
                        text = card.note,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.text,
                    )
                }
            }
        }

        // Bilingual Examples
        if (examples.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "语境例句",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.muted,
                    )
                    if (examples.any { it.zh.isNotBlank() }) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable { hideExampleZh = !hideExampleZh }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = if (hideExampleZh) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                contentDescription = null,
                                tint = palette.muted,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (hideExampleZh) "显示译文" else "隐藏译文",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                            )
                        }
                    }
                }

                examples.forEach { ex ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surfaceSubtle,
                        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = highlightSentence(ex.en, highlightTerms, palette.learn),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.text,
                                )
                                if (ex.zh.isNotBlank() && !hideExampleZh) {
                                    Text(
                                        text = ex.zh,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.muted,
                                    )
                                }
                            }
                            IconButton(
                                onClick = { speechEngine.speakSentence(ex.en) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.VolumeUp,
                                    contentDescription = "朗读例句",
                                    tint = palette.learn,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Word Forms
        if (card.wordForms.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "词形变化",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.muted,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    card.wordForms.forEach { wf ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = palette.surfaceSubtle,
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = wf.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.muted,
                                )
                                Text(
                                    text = wf.form,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.text,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Collocations (clickable for offline neural TTS!)
        if (card.collocations.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "高频搭配（点击朗读）",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.muted,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    card.collocations.forEach { col ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.learnSoft.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, palette.learn.copy(alpha = 0.2f)),
                            modifier = Modifier.clickable { speechEngine.speakSentence(col.phrase) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = col.phrase,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.learn,
                                )
                                if (col.meaning.isNotBlank()) {
                                    Text(
                                        text = col.meaning,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.muted,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Derivatives
        if (card.derivatives.isNotEmpty()) {
            RelatedWordsBlock(
                title = "同根派生",
                items = card.derivatives,
                wordLookup = wordLookup,
                speechEngine = speechEngine,
                onSelectRelatedWord = onSelectRelatedWord,
            )
        }

        // Synonyms
        if (card.synonyms.isNotEmpty()) {
            RelatedWordsBlock(
                title = "近义辨析",
                items = card.synonyms,
                wordLookup = wordLookup,
                speechEngine = speechEngine,
                onSelectRelatedWord = onSelectRelatedWord,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelatedWordsBlock(
    title: String,
    items: List<com.beizeng.wordapp.model.RelatedWordEntry>,
    wordLookup: Map<String, WordCard>,
    speechEngine: SpeechEngine,
    onSelectRelatedWord: ((WordCard) -> Unit)?,
) {
    val palette = WordAppTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = palette.muted,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items.forEach { rel ->
                val linked = wordLookup[rel.word.lowercase()]
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (linked != null) palette.reviewSoft else palette.surfaceSubtle,
                    border = BorderStroke(
                        1.dp,
                        if (linked != null) palette.review.copy(alpha = 0.3f) else palette.border,
                    ),
                    modifier = Modifier.clickable {
                        speechEngine.speakPronunciation(rel.word, null)
                        if (linked != null) onSelectRelatedWord?.invoke(linked)
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = rel.word,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (linked != null) palette.review else palette.text,
                        )
                        if (!rel.pos.isNullOrBlank()) {
                            Text(
                                text = rel.pos,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                            )
                        }
                        if (rel.meaning.isNotBlank()) {
                            Text(
                                text = rel.meaning,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun highlightSentence(
    sentence: String,
    terms: List<String>,
    highlightColor: Color,
): AnnotatedString {
    if (terms.isEmpty()) return AnnotatedString(sentence)
    val escaped = terms.joinToString("|") { Regex.escape(it) }
    val regex = Regex("\\b($escaped)\\b", RegexOption.IGNORE_CASE)
    val matches = regex.findAll(sentence).toList()
    if (matches.isEmpty()) return AnnotatedString(sentence)

    return buildAnnotatedString {
        var cursor = 0
        for (m in matches) {
            if (m.range.first > cursor) {
                append(sentence.substring(cursor, m.range.first))
            }
            withStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.Bold)) {
                append(sentence.substring(m.range.first, m.range.last + 1))
            }
            cursor = m.range.last + 1
        }
        if (cursor < sentence.length) {
            append(sentence.substring(cursor))
        }
    }
}
