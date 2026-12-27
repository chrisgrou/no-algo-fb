package com.chrisgrou.sanebook.feed

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.chrisgrou.sanebook.R

/** Facebook's reactions, in the order feed_reader.js numbers them. */
enum class Reaction(val label: String, val icon: Int) {
    Like("Μου αρέσει", R.drawable.reaction_like),
    Love("Υπέροχο", R.drawable.reaction_love),
    Care("Νοιάζομαι", R.drawable.reaction_care),
    Haha("Χαχα", R.drawable.reaction_haha),
    Wow("Ουάου", R.drawable.reaction_wow),
    Sad("Λυπάμαι", R.drawable.reaction_sad),
    Angry("Έξαλλος/η", R.drawable.reaction_angry),
}

/** The user's own reaction, or nothing. */
@Composable
fun MyReaction(index: Int?, size: Dp) {
    val reaction = index?.let { Reaction.entries.getOrNull(it) } ?: return
    Image(painterResource(reaction.icon), contentDescription = reaction.label, modifier = Modifier.size(size))
}
