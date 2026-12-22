package nl.petrichor.app.data.feedback

/** What a piece of feedback is about. [label] is shown in the feedback dialog and in the mail subject. */
enum class FeedbackCategory(
    val label: String,
) {
    BUG("Bug"),
    IDEA("Idea"),
    OTHER("Other"),
}
