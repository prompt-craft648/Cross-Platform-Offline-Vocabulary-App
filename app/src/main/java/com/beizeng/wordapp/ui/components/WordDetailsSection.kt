package com.beizeng.wordapp.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.SlowMotionVideo
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.beizeng.wordapp.audio.AudioOwner
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.model.AppSettings
import com.beizeng.wordapp.model.WordCard
import com.beizeng.wordapp.ui.theme.WordAppTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun PhoneticPillsRow(
    card: WordCard,
    speechEngine: SpeechEngine,
    speechLang: String,
    activePronIndex: Int? = null,
    showSlowButton: Boolean = true,
    centered: Boolean = true,
    audioOwner: AudioOwner = AudioOwner.STUDY,
    modifier: Modifier = Modifier,
) {
    val palette = WordAppTheme.palette
    val prons = remember(card.id, card.pronunciations, card.phonetic) {
        card.effectivePronunciations()
    }
    // Track last selected pronunciation so "慢读" plays the exact selected POS variant (P1-04 #9)!
    var selectedPronIndex by remember(card.id) { mutableIntStateOf(0) }
    var contrastPlayingIndex by remember(card.id) { mutableStateOf<Int?>(null) }

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (centered) Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (prons.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.learnSoft,
                modifier = Modifier.clickable {
                    speechEngine.speakPronunciation(card.word, null, slow = false, owner = audioOwner)
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = "朗读",
                        tint = palette.learn,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("发音", style = MaterialTheme.typography.labelLarge, color = palette.learn)
                }
            }
        } else {
            prons.forEachIndexed { idx, pron ->
                val isPlaying = (activePronIndex ?: contrastPlayingIndex) == idx
                val isSelected = prons.size > 1 && selectedPronIndex == idx && !isPlaying
                val ipa = pron.displayIpa(speechLang)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = when {
                        isPlaying -> palette.learn
                        isSelected -> palette.learnSoft
                        else -> palette.surfaceSubtle
                    },
                    modifier = Modifier.combinedClickable(
                        onClick = {
                            selectedPronIndex = idx
                            contrastPlayingIndex = null
                            speechEngine.speakPronunciation(card.word, pron, slow = false, owner = audioOwner)
                        },
                        onLongClick = {
                            if (prons.size > 1) {
                                speechEngine.speakHeteronymContrast(
                                    word = card.word,
                                    prons = prons,
                                    owner = audioOwner,
                                    onStepIndex = { step -> contrastPlayingIndex = step },
                                )
                            } else {
                                contrastPlayingIndex = null
                                speechEngine.speakPronunciation(card.word, pron, slow = true, owner = audioOwner)
                            }
                        },
                    ),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "朗读该读音（多音词长按对比听）",
                            tint = if (isPlaying) palette.onLearn else palette.learn,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        if (!pron.pos.isNullOrBlank()) {
                            Text(
                                text = pron.pos,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (isPlaying) palette.onLearn else palette.review,
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            text = ipa.ifBlank { card.word },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isPlaying) palette.onLearn else palette.text,
                        )
                    }
                }
            }
        }

        if (showSlowButton) {
            val targetPron = prons.getOrNull(selectedPronIndex) ?: prons.firstOrNull()
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.surfaceSubtle,
                modifier = Modifier.clickable {
                    contrastPlayingIndex = null
                    speechEngine.speakPronunciation(card.word, targetPron, slow = true, owner = audioOwner)
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SlowMotionVideo,
                        contentDescription = "慢速朗读当前选中读音",
                        tint = palette.muted,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("慢读", style = MaterialTheme.typography.labelMedium, color = palette.muted)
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
    onLookupRelatedWord: (suspend (String) -> WordCard?)? = null,
    onSelectRelatedWord: ((WordCard) -> Unit)? = null,
    compact: Boolean = false,
    audioOwner: AudioOwner = AudioOwner.STUDY,
    modifier: Modifier = Modifier,
) {
    val palette = WordAppTheme.palette
    var hideExampleZh by remember(card.id, settings.hideExampleZhByDefault) {
        mutableStateOf(settings.hideExampleZhByDefault)
    }
    var showExtras by remember(card.id) { mutableStateOf(!compact) }

    val highlightTerms = remember(card.id, card.word, card.wordForms) {
        buildList {
            add(card.word)
            card.wordForms.forEach { wf ->
                wf.form.split('/', ',', ';').map { it.trim() }.filter { it.length >= 2 }.forEach { add(it) }
            }
        }.distinctBy { it.lowercase() }.sortedByDescending { it.length }
    }

    val examples = remember(card.id, card.examples, card.example) { card.effectiveExamples() }
    val hasExtraBlocks = card.wordForms.isNotEmpty() || card.collocations.isNotEmpty() ||
        card.derivatives.isNotEmpty() || card.synonyms.isNotEmpty()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        // Core Definitions — crisp editorial typography, zero borders
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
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
                        style = MaterialTheme.typography.bodySmall,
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
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (card.englishMeaning.isNotBlank()) palette.muted else palette.text,
                )
            }
        }

        // Personal Note (light tonal strip)
        if (card.note.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.warnSoft)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text("笔记", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = palette.warn)
                Text(card.note, style = MaterialTheme.typography.bodySmall, color = palette.text)
            }
        }

        // Examples — sleek left-bar quote style instead of heavy boxes
        if (examples.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("例句", style = MaterialTheme.typography.labelMedium, color = palette.muted)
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceSubtle.copy(alpha = 0.72f))
                            .clickable { speechEngine.speakSentence(ex.en, owner = audioOwner) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "朗读例句",
                            tint = palette.learn,
                            modifier = Modifier.padding(top = 2.dp).size(18.dp),
                        )
                    }
                }
            }
        }

        // Extra lexical richness (wordForms / collocations / derivatives / synonyms)
        if (hasExtraBlocks) {
            if (compact && !showExtras) {
                Text(
                    text = "展开词形、搭配与派生词 ▾",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.learn,
                    modifier = Modifier.clickable { showExtras = true }.padding(vertical = 2.dp),
                )
            } else {
                if (card.collocations.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("高频搭配", style = MaterialTheme.typography.labelMedium, color = palette.muted)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            card.collocations.forEach { col ->
                                Surface(
                                    shape = RoundedCornerShape(9.dp),
                                    color = palette.learnSoft.copy(alpha = 0.6f),
                                    modifier = Modifier.clickable { speechEngine.speakSentence(col.phrase, owner = audioOwner) },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(col.phrase, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = palette.learn)
                                        if (col.meaning.isNotBlank()) {
                                            Text(col.meaning, style = MaterialTheme.typography.labelSmall, color = palette.muted)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (card.wordForms.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("词形", style = MaterialTheme.typography.labelMedium, color = palette.muted)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            card.wordForms.forEach { wf ->
                                Surface(shape = RoundedCornerShape(8.dp), color = palette.surfaceSubtle) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(wf.label, style = MaterialTheme.typography.labelSmall, color = palette.muted)
                                        Text(wf.form, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = palette.text)
                                    }
                                }
                            }
                        }
                    }
                }

                if (card.derivatives.isNotEmpty()) {
                    RelatedWordsBlock("派生", card.derivatives, speechEngine, audioOwner, onLookupRelatedWord, onSelectRelatedWord)
                }

                if (card.synonyms.isNotEmpty()) {
                    RelatedWordsBlock("近义", card.synonyms, speechEngine, audioOwner, onLookupRelatedWord, onSelectRelatedWord)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelatedWordsBlock(
    title: String,
    items: List<com.beizeng.wordapp.model.RelatedWordEntry>,
    speechEngine: SpeechEngine,
    audioOwner: AudioOwner,
    onLookupRelatedWord: (suspend (String) -> WordCard?)?,
    onSelectRelatedWord: ((WordCard) -> Unit)?,
) {
    val palette = WordAppTheme.palette
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = palette.muted)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items.forEach { rel ->
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = palette.surfaceSubtle,
                    modifier = Modifier.clickable {
                        speechEngine.speakPronunciation(rel.word, null, owner = audioOwner)
                        if (onLookupRelatedWord != null && onSelectRelatedWord != null) {
                            scope.launch {
                                onLookupRelatedWord(rel.word)?.let { found ->
                                    onSelectRelatedWord(found)
                                }
                            }
                        }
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
                            color = palette.text,
                        )
                        if (rel.meaning.isNotBlank()) {
                            Text(rel.meaning, style = MaterialTheme.typography.labelSmall, color = palette.muted)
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
