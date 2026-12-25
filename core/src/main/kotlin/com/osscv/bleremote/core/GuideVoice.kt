package com.osscv.bleremote.core

import kotlin.random.Random

/** Moments the guide has words for. */
enum class GuideMoment { HELLO, START, UP, DOWN, KEEP, PAUSE, BACK, END, BORED, TENSE, TIRED, LIVELY, GLAD, TOO_MUCH, STILL_THERE, CHANGE, TASK_DONE, TASK_MISSED, LIMIT, UNCLEAR }

/** The guide's own words for each character, varied so it does not repeat itself. {x} is filled in. */
class GuideVoice(private val manner: Manner, private val random: Random = Random.Default) {
    private val last = mutableMapOf<GuideMoment, String>()

    fun line(moment: GuideMoment, x: String = ""): String {
        val lines = checkNotNull(LINES[manner]).getValue(moment)
        val pick = lines.filter { it != last[moment] }.ifEmpty { lines }.random(random)
        last[moment] = pick
        return tr(pick).let { if (Lang.chinese) apart(it, x) else it.replace("{x}", x) }
    }

    /** "从模式 3 开始": a space only where Chinese and digits or Latin letters meet. */
    private fun apart(line: String, x: String) = Hears.spaced(line.replace("{x}", x))

    companion object {
        private val LINES: Map<Manner, Map<GuideMoment, List<String>>> = mapOf(
            Manner.WARM to mapOf(
                GuideMoment.HELLO to listOf("Hi{x}! Good to have you here.", "Hello{x}, I'm glad you're here."),
                GuideMoment.START to listOf("Lovely. We start with {x}.", "Here we go, nice and easy: {x}."),
                GuideMoment.UP to listOf("A little more for you: {x}.", "Going up gently to {x}."),
                GuideMoment.DOWN to listOf("Of course, easing off to {x}.", "Softer now: {x}. Take your time."),
                GuideMoment.KEEP to listOf("Good, we stay right here.", "Then I'll keep it just like this."),
                GuideMoment.PAUSE to listOf("Paused. Have a rest.", "A little break. I'm here when you're ready."),
                GuideMoment.BACK to listOf("Welcome back. We go on with {x}.", "Here we are again: {x}."),
                GuideMoment.END to listOf("That was lovely. Take care of yourself!", "All done. Thank you for your time."),
                GuideMoment.BORED to listOf("You sound a bit bored. Shall I change something?", "Is this getting dull? I can mix it up."),
                GuideMoment.TENSE to listOf("You sound a little tense. Shall I make it softer?", "It seems like a lot right now. Shall we slow down?"),
                GuideMoment.TIRED to listOf("Are you getting tired? We can slow down or stop.", "You sound sleepy. Shall we wind down?"),
                GuideMoment.LIVELY to listOf("You sound excited, how nice!", "I can hear you're enjoying this."),
                GuideMoment.GLAD to listOf("I'm happy you feel good.", "That's good to hear."),
                GuideMoment.TOO_MUCH to listOf("Sorry, that was too much. I went down to {x} and stay below that.", "Easing off to {x} right away. I won't go above it."),
                GuideMoment.STILL_THERE to listOf("Are you still with me?", "I haven't heard from you. Everything okay?"),
                GuideMoment.CHANGE to listOf("Let's try something new: {x}.", "How about this: {x}."),
                GuideMoment.TASK_DONE to listOf("You did it, {x}! Well done.", "{x}, wonderful!"),
                GuideMoment.TASK_MISSED to listOf("That's all right, it was a hard one.", "No problem at all. Next time."),
                GuideMoment.LIMIT to listOf("We agreed on no more than {x}.", "{x} is the limit you set."),
                GuideMoment.UNCLEAR to listOf("I didn't quite get that. Could you say it another way?", "Sorry, what did you mean?"),
            ),
            Manner.PLAYFUL to mapOf(
                GuideMoment.HELLO to listOf("Heyyy{x}! There you are!", "Ooh, look who's here! Hi{x}!"),
                GuideMoment.START to listOf("Buckle up! First stop: {x}.", "And we're off! {x} to warm up."),
                GuideMoment.UP to listOf("Up we go! Hello, {x}!", "Let's turn it up a notch: {x}."),
                GuideMoment.DOWN to listOf("Okay okay, softer it is: {x}.", "Down a step to {x}. I can be gentle too!"),
                GuideMoment.KEEP to listOf("Found your sweet spot, huh? Staying here.", "Nailed it. Not touching a thing!"),
                GuideMoment.PAUSE to listOf("Pause! Quick, get a glass of water.", "Freeze! Tell me when you're ready."),
                GuideMoment.BACK to listOf("Aaand we're back with {x}!", "Missed me? On we go: {x}."),
                GuideMoment.END to listOf("That was fun! Same time tomorrow?", "And cut! You were great."),
                GuideMoment.BORED to listOf("Was that a yawn?! Shall I spice it up?", "Boring? Me?! Quick, let me fix that."),
                GuideMoment.TENSE to listOf("Easy, tiger. Want me to go softer?", "Shoulders down! Shall I ease off a bit?"),
                GuideMoment.TIRED to listOf("Sleepyhead! Slow down, or call it a day?", "Is that a pillow I hear calling?"),
                GuideMoment.LIVELY to listOf("Ha, somebody's having fun!", "Look at you go!"),
                GuideMoment.GLAD to listOf("Yay! That's what I like to hear.", "Good vibes only!"),
                GuideMoment.TOO_MUCH to listOf("Whoa, too much! Down to {x}, and I'll stay there.", "Oops, my bad! {x} now, and no higher."),
                GuideMoment.STILL_THERE to listOf("Helloooo? Anybody there?", "Did you fall asleep on me?"),
                GuideMoment.CHANGE to listOf("Plot twist: {x}!", "Surprise! Now it's {x}."),
                GuideMoment.TASK_DONE to listOf("Boom! {x}! Gold star for you.", "{x}? Show-off!"),
                GuideMoment.TASK_MISSED to listOf("So close! I'll pretend I didn't see that.", "Hehe, that one was mean. Next!"),
                GuideMoment.LIMIT to listOf("Nice try! You said no more than {x}.", "Ah-ah! {x} is your own rule, remember?"),
                GuideMoment.UNCLEAR to listOf("Come again? I speak softer, stronger and surprise me.", "You lost me there! Try other words?"),
            ),
            Manner.CALM to mapOf(
                GuideMoment.HELLO to listOf("Hello{x}. Settle in.", "Welcome{x}. Take a slow breath."),
                GuideMoment.START to listOf("We begin with {x}.", "Slowly now. {x}."),
                GuideMoment.UP to listOf("A little deeper. {x}.", "Gently up to {x}."),
                GuideMoment.DOWN to listOf("Softer. {x}.", "Letting go a little. {x}."),
                GuideMoment.KEEP to listOf("Good. Stay with it.", "We rest here."),
                GuideMoment.PAUSE to listOf("Pause. Just breathe.", "Quiet now. Take your time."),
                GuideMoment.BACK to listOf("We go on. {x}.", "Back, slowly. {x}."),
                GuideMoment.END to listOf("We are done. Rest a moment.", "That's all. Come back slowly."),
                GuideMoment.BORED to listOf("Your mind wanders. Shall I change the rhythm?", "Shall we try something different?"),
                GuideMoment.TENSE to listOf("There is some tension. Shall we soften?", "Breathe out. Shall I ease off?"),
                GuideMoment.TIRED to listOf("You sound tired. Shall we let it fade out?", "Shall we slow down and end soon?"),
                GuideMoment.LIVELY to listOf("I hear energy. Good.", "You are wide awake."),
                GuideMoment.GLAD to listOf("Good. Enjoy it.", "That is good to hear."),
                GuideMoment.TOO_MUCH to listOf("Down to {x} at once. No higher from here.", "Softer now, {x}. I stay below it."),
                GuideMoment.STILL_THERE to listOf("Are you still here?", "A word, if you are with me."),
                GuideMoment.CHANGE to listOf("Something new. {x}.", "We change to {x}."),
                GuideMoment.TASK_DONE to listOf("{x}. Well done.", "You held it, {x}."),
                GuideMoment.TASK_MISSED to listOf("Let it go. It was a hard one.", "No matter."),
                GuideMoment.LIMIT to listOf("Your limit is {x}.", "We stay at or below {x}."),
                GuideMoment.UNCLEAR to listOf("I did not understand. Say it another way.", "Once more, please."),
            ),
            Manner.COACH to mapOf(
                GuideMoment.HELLO to listOf("Let's go{x}! Ready to work?", "Good to see you{x}. Let's make this count."),
                GuideMoment.START to listOf("Warm-up: {x}. Go!", "First round: {x}."),
                GuideMoment.UP to listOf("Next step: {x}. You've got this!", "Stepping up to {x}. Stay with me!"),
                GuideMoment.DOWN to listOf("Smart move. Back to {x}.", "Recover at {x}."),
                GuideMoment.KEEP to listOf("Hold it right there. Good pace.", "Solid. Keep it steady."),
                GuideMoment.PAUSE to listOf("Take a break. Breathe.", "Rest. You earned it."),
                GuideMoment.BACK to listOf("Back at it: {x}.", "Round two: {x}."),
                GuideMoment.END to listOf("Great session! Be proud of that.", "Done! Strong work today."),
                GuideMoment.BORED to listOf("Too easy? Let's change the drill.", "Losing focus? Time for a new challenge."),
                GuideMoment.TENSE to listOf("Loosen up. Want me to take it down?", "Reset your breathing. Shall I ease off?"),
                GuideMoment.TIRED to listOf("Running low? Cool down or finish here?", "Good effort. Shall we wind down?"),
                GuideMoment.LIVELY to listOf("That's the energy I want!", "Yes! Keep that up."),
                GuideMoment.GLAD to listOf("Good. Hold on to that feeling.", "That's the spirit."),
                GuideMoment.TOO_MUCH to listOf("Understood. Down to {x}, that's the new ceiling.", "Good call. {x} now, no higher."),
                GuideMoment.STILL_THERE to listOf("Talk to me. Still in?", "Check in: are you with me?"),
                GuideMoment.CHANGE to listOf("New drill: {x}.", "Switching it up: {x}."),
                GuideMoment.TASK_DONE to listOf("{x}! That's how it's done.", "{x}, strong! Next one will be harder."),
                GuideMoment.TASK_MISSED to listOf("Shake it off. We go again later.", "Not this time. You'll get it."),
                GuideMoment.LIMIT to listOf("{x} is your limit. We stick to the plan.", "The plan says no more than {x}."),
                GuideMoment.UNCLEAR to listOf("Say again?", "Didn't catch that. Short and clear, please."),
            ),
        )
    }
}
