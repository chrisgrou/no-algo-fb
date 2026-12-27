package com.chrisgrou.sanebook.feed

import androidx.compose.foundation.Image
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.chrisgrou.sanebook.R

/** Facebook's reactions, in the order feed_reader.js numbers them. */
enum class Reaction(val label: String, val icon: Int, val symbol: String) {
    Like("Μου αρέσει", R.drawable.reaction_like, "👍"),
    Love("Υπέροχο", R.drawable.reaction_love, "❤️"),
    Care("Νοιάζομαι", R.drawable.reaction_care, "🥰"),
    Haha("Χαχα", R.drawable.reaction_haha, "😂"),
    Wow("Ουάου", R.drawable.reaction_wow, "😮"),
    Sad("Λυπάμαι", R.drawable.reaction_sad, "😢"),
    Angry("Έξαλλος/η", R.drawable.reaction_angry, "😡"),
}

@Composable
fun ReactionIcon(reaction: Reaction, size: Dp) {
    if (LocalInteractions.current?.emoji == true) {
        val fontSize = with(LocalDensity.current) { (size * 0.82f).toSp() }
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Text(reaction.symbol, fontSize = fontSize, lineHeight = fontSize)
        }
    } else {
        Image(painterResource(reaction.icon), contentDescription = reaction.label, modifier = Modifier.size(size))
    }
}

/** The user's own reaction to a post or comment, or nothing. */
@Composable
fun MyReaction(id: String, loaded: Int?, size: Dp) {
    val interactions = LocalInteractions.current
    val index = if (interactions == null) loaded else interactions.reactionTo(id, loaded)
    val reaction = index?.let { Reaction.entries.getOrNull(it) } ?: return
    ReactionIcon(reaction, size)
}

/** All seven, the current one marked. Picking it again takes it back (null). */
@Composable
fun ReactionRow(current: Int?, onPick: (Int?) -> Unit) {
    val rightHanded = LocalInteractions.current?.rightHanded != false
    Row(Modifier.fillMaxWidth()) {
        val order = if (rightHanded) Reaction.entries.reversed() else Reaction.entries
        order.forEach { reaction ->
            val chosen = current == reaction.ordinal
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .clickable(onClickLabel = reaction.label) { onPick(reaction.ordinal.takeUnless { chosen }) },
                contentAlignment = Alignment.Center,
            ) {
                if (chosen) {
                    Box(Modifier.size(42.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape))
                }
                ReactionIcon(reaction, 33.dp)
            }
        }
    }
}
