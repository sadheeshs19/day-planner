package com.vish.dayplanner

/** A ready-made morning posture routine, about 10 minutes. Each exercise becomes its own step in the plan. */
object Posture {

    class Exercise(val title: String, val mins: Int, val how: String, val needsStick: Boolean = false)

    val exercises = listOf(
        Exercise("Shoulder pass-throughs", 1,
            "Hold the stick with a wide grip, arms straight. Slowly lift it over your head and down behind you, then bring it back to the front. 10 times. Widen your grip if your shoulders pinch.", true),
        Exercise("Stick hip hinges", 2,
            "Hold the stick along your spine so it touches the back of your head, your upper back and your tailbone. Soften your knees, push your hips back and lean forward from the hips, keeping all three points touching. Stand back up. 10 times.", true),
        Exercise("Dead hangs", 2,
            "Grip the pull-up bar with hands shoulder-width apart and hang with straight arms. Let your shoulders stretch and breathe slowly. 3 rounds of 20 to 30 seconds, with a short rest between."),
        Exercise("Wall angels", 2,
            "Stand with your head, upper back and bottom against a wall, feet a little forward. Put your arms on the wall in a W shape. Slowly slide them up to a Y and back down, keeping them on the wall. 10 times."),
        Exercise("Chin tucks", 1,
            "Stand or sit tall. Gently draw your head straight back, like making a double chin, without tipping it down. Hold for 3 seconds, then relax. 10 times."),
        Exercise("Cat-cow", 2,
            "On the mat, on hands and knees. Breathe in and let your belly drop as you lift your chest and head. Breathe out and round your back up, chin toward your chest. 10 slow rounds."),
        Exercise("Light dumbbell rows", 3,
            "Take a light dumbbell. Put the other hand and knee on a chair or bench, back flat. Pull the dumbbell up to your ribs, squeezing your shoulder blade back, then lower it slowly. 10 each arm, 2 rounds.")
    )

    const val STICK_NOTE = "When you have the stick"
}
