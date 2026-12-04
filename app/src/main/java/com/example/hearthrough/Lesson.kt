package com.example.hearthrough

data class Keyword(
    val term: String,
    val meaning: String
)

data class ParagraphMaterial(
    val original: String,
    val translation: String,
    val keywords: List<Keyword>,
    val startMs: Long = -1L,
    val endMs: Long = -1L
)

object SampleLesson {

    val paragraphs: List<ParagraphMaterial> = listOf(
        ParagraphMaterial(
            original = "Most people believe that listening is something we do automatically. We hear a voice, we understand the words, and we move on. But true listening is not automatic. It is a skill we can build, one conversation at a time.",
            translation = "大多数人认为倾听是一种自动发生的行为。我们听到声音，理解词语，然后继续做自己的事。但真正的倾听并不是自动的。它是一项可以培养的技能，需要一次又一次的对话来练习。",
            keywords = listOf(
                Keyword("automatically", "自动地"),
                Keyword("move on", "继续向前；转到别的事"),
                Keyword("build a skill", "培养技能")
            )
        ),
        ParagraphMaterial(
            original = "Real listening begins with a decision. You decide that the other person matters more than the reply you are preparing. That small choice changes everything. It turns a conversation from a contest into a connection.",
            translation = "真正的倾听始于一个决定。你决定对方比你正在准备的回答更重要。这个小小的选择会改变一切。它把对话从一场较量变成一次连接。",
            keywords = listOf(
                Keyword("begin with", "始于"),
                Keyword("matter", "要紧；重要"),
                Keyword("contest", "竞赛；较量"),
                Keyword("connection", "连接")
            )
        ),
        ParagraphMaterial(
            original = "The first step is simple but hard: stop preparing your answer. When someone is speaking, notice the urge to interrupt. Let that urge pass. Give the speaker your full attention, even if the pause feels uncomfortable.",
            translation = "第一步简单却困难：停止准备你的回答。当别人说话时，留意自己想要打断的冲动。让这种冲动过去。即使沉默让人不舒服，也要把全部注意力给说话者。",
            keywords = listOf(
                Keyword("prepare your answer", "准备回答"),
                Keyword("urge", "冲动"),
                Keyword("interrupt", "打断"),
                Keyword("full attention", "全部注意力")
            )
        ),
        ParagraphMaterial(
            original = "Then listen for the feeling behind the words. A person may say, \"I'm fine,\" while their voice says something else. Tone, pace, and silence carry meaning too. Good listeners hear what is not said.",
            translation = "然后去听话语背后的情绪。一个人可能嘴上说“我没事”，但声音却透露着别的信息。语气、语速和沉默同样承载意义。好的倾听者能听见没有说出口的话。",
            keywords = listOf(
                Keyword("behind the words", "话语背后"),
                Keyword("tone", "语气"),
                Keyword("pace", "语速"),
                Keyword("what is not said", "没有说出口的话")
            )
        ),
        ParagraphMaterial(
            original = "Finally, ask one honest question. Not a question that proves you are right, but one that helps you understand. \"What was that like for you?\" is often enough. The goal is curiosity, not agreement.",
            translation = "最后，问一个真诚的问题。不是证明自己正确的问题，而是帮助你理解对方的问题。“那对你来说是什么感觉？”通常就足够了。目标是好奇，而不是赞同。",
            keywords = listOf(
                Keyword("honest", "真诚的"),
                Keyword("prove", "证明"),
                Keyword("curiosity", "好奇心"),
                Keyword("agreement", "赞同")
            )
        ),
        ParagraphMaterial(
            original = "Small habits add up. Each time you listen well, you make it easier to listen well again. Over weeks and months, people begin to notice. They trust you more, and they tell you things they have never told anyone else.",
            translation = "小习惯会累积。每一次好好倾听，都会让下一次倾听变得更容易。几周、几个月之后，人们开始注意到变化。他们更信任你，也会告诉你从未告诉过别人的事。",
            keywords = listOf(
                Keyword("add up", "累积"),
                Keyword("notice", "注意到"),
                Keyword("trust", "信任"),
                Keyword("tell", "告诉")
            )
        )
    )
}
