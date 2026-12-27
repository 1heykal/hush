package dev.heykal.hush

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Daily content, bundled and offline: one quote and one recommendation per kind
 * (podcast / book / stuff), rotating deterministically by date so the whole day
 * agrees with itself and tomorrow is different. No network, no account.
 */
object Daily {
    data class Quote(val text: String, val author: String)
    data class Rec(val kind: String, val title: String, val why: String, val url: String)

    private fun dayIndex(offset: Int): Int =
        Math.floorMod(LocalDate.now().toEpochDay() + offset, 10_000L).toInt()

    fun quote(): Quote = QUOTES[dayIndex(0) % QUOTES.size]
    fun recs(): List<Rec> = pick(PODCASTS, BOOKS, STUFF)

    private fun pick(pod: List<Rec>, book: List<Rec>, stuff: List<Rec>, refresh: Int = 0): List<Rec> = listOf(
        pod[(dayIndex(0) + refresh * 5) % pod.size],
        book[(dayIndex(7) + refresh * 11) % book.size],
        stuff[(dayIndex(13) + refresh * 17) % stuff.size],
    )

    /** Picks refresher: each tap rolls a new trio, remembered for the rest of the day. */
    fun refreshCount(ctx: Context): Int {
        val p = ctx.getSharedPreferences("hush_picks", Context.MODE_PRIVATE)
        return if (p.getString("date", "") == LocalDate.now().toString()) p.getInt("count", 0) else 0
    }

    fun bumpRefresh(ctx: Context): Int {
        val next = refreshCount(ctx) + 1
        ctx.getSharedPreferences("hush_picks", Context.MODE_PRIVATE).edit()
            .putString("date", LocalDate.now().toString()).putInt("count", next).apply()
        return next
    }

    /**
     * Private local suggestions file: imported once from Settings, stored in app
     * storage, never leaves the phone. Format:
     * {"podcasts":[{"title","why","url"}], "books":[...], "stuff":[...]}
     * Any missing/empty list falls back to the bundled one.
     */
    fun recs(ctx: Context, refresh: Int = refreshCount(ctx)): List<Rec> {
        val imported = runCatching { parse(java.io.File(ctx.filesDir, FILE).readText()) }.getOrNull()
            ?: return pick(PODCASTS, BOOKS, STUFF, refresh)
        return pick(
            imported.first.ifEmpty { PODCASTS },
            imported.second.ifEmpty { BOOKS },
            imported.third.ifEmpty { STUFF },
            refresh,
        )
    }

    const val FILE = "suggestions.json"

    /** Validate + store an imported suggestions file. Returns total entries, or -1 if invalid. */
    fun import(ctx: Context, text: String): Int {
        val parsed = runCatching { parse(text) }.getOrNull() ?: return -1
        val total = parsed.first.size + parsed.second.size + parsed.third.size
        if (total == 0) return -1
        java.io.File(ctx.filesDir, FILE).writeText(text)
        return total
    }

    fun importedAt(ctx: Context): Long =
        java.io.File(ctx.filesDir, FILE).takeIf { it.exists() }?.lastModified() ?: 0L

    private fun parse(text: String): Triple<List<Rec>, List<Rec>, List<Rec>> {
        val o = org.json.JSONObject(text)
        fun list(key: String, kind: String): List<Rec> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val e = a.optJSONObject(i) ?: return@mapNotNull null
                val title = e.optString("title").trim()
                val url = e.optString("url").trim()
                if (title.isEmpty() || !url.startsWith("http")) null
                else Rec(kind, title, e.optString("why").trim(), url)
            }
        }
        return Triple(list("podcasts", "PODCAST"), list("books", "BOOK"), list("stuff", "WATCH"))
    }

    private val QUOTES = listOf(
        Quote("How we spend our days is, of course, how we spend our lives.", "Annie Dillard"),
        Quote("Attention is the rarest and purest form of generosity.", "Simone Weil"),
        Quote("The impediment to action advances action. What stands in the way becomes the way.", "Marcus Aurelius"),
        Quote("We suffer more often in imagination than in reality.", "Seneca"),
        Quote("No man is free who is not master of himself.", "Epictetus"),
        Quote("You could leave life right now. Let that determine what you do and say and think.", "Marcus Aurelius"),
        Quote("It is not death that a man should fear, but he should fear never beginning to live.", "Marcus Aurelius"),
        Quote("He who has a why to live can bear almost any how.", "Friedrich Nietzsche"),
        Quote("Man is not made better by being left alone; he is made better by being challenged.", "Unknown"),
        Quote("The soul becomes dyed with the color of its thoughts.", "Marcus Aurelius"),
        Quote("Waste no more time arguing what a good man should be. Be one.", "Marcus Aurelius"),
        Quote("If it is not right, do not do it; if it is not true, do not say it.", "Marcus Aurelius"),
        Quote("Luck is what happens when preparation meets opportunity.", "Seneca"),
        Quote("We learn more from failure than from success.", "Samuel Smiles"),
        Quote("Whether you think you can or you think you can't, you're right.", "Henry Ford"),
        Quote("The best time to plant a tree was twenty years ago. The second best time is now.", "Chinese proverb"),
        Quote("Discipline is choosing between what you want now and what you want most.", "Abraham Lincoln (attributed)"),
        Quote("A year from now you may wish you had started today.", "Karen Lamb"),
        Quote("It always seems impossible until it's done.", "Nelson Mandela"),
        Quote("What you do every day matters more than what you do once in a while.", "Gretchen Rubin"),
        Quote("Focus is a matter of deciding what things you're not going to do.", "John Carmack"),
        Quote("Simplicity is prerequisite for reliability.", "Edsger Dijkstra"),
        Quote("Programs must be written for people to read, and only incidentally for machines to execute.", "Harold Abelson"),
        Quote("Make it work, make it right, make it fast.", "Kent Beck"),
        Quote("The most dangerous phrase in the language is: we've always done it this way.", "Grace Hopper"),
        Quote("Debugging is twice as hard as writing the code in the first place.", "Brian Kernighan"),
        Quote("First, solve the problem. Then, write the code.", "John Johnson"),
        Quote("Knowledge is of no value unless you put it into practice.", "Anton Chekhov"),
        Quote("Reading is essential for those who seek to rise above the ordinary.", "Jim Rohn"),
        Quote("A reader lives a thousand lives before he dies.", "George R.R. Martin"),
        Quote("Until I feared I would lose it, I never loved to read. One does not love breathing.", "Harper Lee"),
        Quote("Cinema is a matter of what's in the frame and what's out.", "Martin Scorsese"),
        Quote("Every film should have a beginning, a middle and an end, but not necessarily in that order.", "Jean-Luc Godard"),
        Quote("Art is never finished, only abandoned.", "Leonardo da Vinci"),
        Quote("Inspiration exists, but it has to find you working.", "Pablo Picasso"),
        Quote("The scariest moment is always just before you start.", "Stephen King"),
        Quote("You can't use up creativity. The more you use, the more you have.", "Maya Angelou"),
        Quote("Either write something worth reading or do something worth writing.", "Benjamin Franklin"),
        Quote("The secret of getting ahead is getting started.", "Mark Twain"),
        Quote("It is never too late to be what you might have been.", "George Eliot"),
        Quote("Do what you can, with what you have, where you are.", "Theodore Roosevelt"),
        Quote("Whether you think you can or you think you can't, you're right.", "Henry Ford"),
        Quote("Hardships often prepare ordinary people for an extraordinary destiny.", "C.S. Lewis"),
        Quote("Believe you can and you're halfway there.", "Theodore Roosevelt"),
        Quote("Act as if what you do makes a difference. It does.", "William James"),
        Quote("Success is not final; failure is not fatal: it is the courage to continue that counts.", "Winston Churchill"),
        Quote("The only way to do great work is to love what you do.", "Steve Jobs"),
        Quote("Stay hungry, stay foolish.", "Stewart Brand"),
        Quote("What lies in our power to do, lies in our power not to do.", "Aristotle"),
        Quote("Knowing yourself is the beginning of all wisdom.", "Aristotle"),
        Quote("The unexamined life is not worth living.", "Socrates"),
        Quote("I think, therefore I am.", "René Descartes"),
        Quote("Man is condemned to be free.", "Jean-Paul Sartre"),
        Quote("One must imagine Sisyphus happy.", "Albert Camus"),
        Quote("In the middle of difficulty lies opportunity.", "Albert Einstein"),
        Quote("Imagination is more important than knowledge.", "Albert Einstein"),
        Quote("Life is really simple, but we insist on making it complicated.", "Confucius"),
        Quote("It does not matter how slowly you go as long as you do not stop.", "Confucius"),
        Quote("Our greatest glory is not in never falling, but in rising every time we fall.", "Confucius"),
        Quote("Everything has beauty, but not everyone sees it.", "Confucius"),
        Quote("The journey of a thousand miles begins with a single step.", "Lao Tzu"),
        Quote("Nature does not hurry, yet everything is accomplished.", "Lao Tzu"),
        Quote("When I let go of what I am, I become what I might be.", "Lao Tzu"),
        Quote("Silence is a source of great strength.", "Lao Tzu"),
        Quote("He who knows others is wise; he who knows himself is enlightened.", "Lao Tzu"),
    )

    private val PODCASTS = listOf(
        Rec("PODCAST", "Database Indexing Explained (with PostgreSQL) — Hussein Nasser", "Hands-on Postgres indexing on an 11-million-row table: seq scan vs index scan, and when indexes hurt writes.", "https://www.youtube.com/watch?v=-qNSXK7s7_w"),
        Rec("PODCAST", "Distributed SQL with Karthik Ranganathan and Sid Choudhury — Software Engineering Daily", "YugabyteDB engineers on sharding, replication and distributed SQL vs Cassandra, Spanner and Aurora — straight DDIA territory.", "https://softwareengineeringdaily.com/podcasts/distributed-sql-with-karthik-ranganathan-and-sidharth-choudhury/"),
        Rec("PODCAST", "BoltDB, InfluxDB, Key-Value Databases with Ben Johnson — The Changelog", "Ben Johnson on B-trees vs LSM trees, BoltDB's operational simplicity and building your own data store.", "https://changelog.com/podcast/170"),
        Rec("PODCAST", "John Carmack: Doom, Quake, VR, AGI, Programming, Video Games, and Rockets — Lex Fridman Podcast", "Five hours with Carmack on programming craft, hard work and building Doom/Quake — the builder episode.", "https://www.youtube.com/watch?v=I845O57ZSy4"),
        Rec("PODCAST", "Controlling Your Dopamine For Motivation, Focus & Satisfaction — Huberman Lab", "The classic dopamine episode: baseline vs peaks, why stacking kills drive, and attaching reward to effort itself.", "https://www.hubermanlab.com/episode/controlling-your-dopamine-for-motivation-focus-and-satisfaction"),
        Rec("PODCAST", "Costco — Acquired", "Acquired's favourite starter: fifty interlocking trade-offs, membership economics and scale economies shared with customers.", "https://www.acquired.fm/episodes/costco"),
        Rec("PODCAST", "Risk Rolls Downhill — CoRecursive", "The Horizon Post Office scandal: a buggy ledger trusted over people, and who bears the risk when software is wrong.", "https://www.corecursive.com/horizon-scandal-with-scott-darlington/"),
        Rec("PODCAST", "Career Fundamentals - Avoid Career Traps by Focusing on Primary Paths of Improvement — Developer Tea", "Against skill-collecting: become a craftsman of a limited toolset by solving a sheer volume of harder problems.", "https://developertea.com/episodes/9f1af38a-f9af-4df5-9b98-c4dc6a30e366"),
        Rec("PODCAST", ".NET Core Global Tools for Developers with Mark Rendle — Hanselminutes", "Scott and Mark Rendle on building and shipping .NET global tools and tapping that ecosystem.", "https://www.hanselminutes.com/650/net-core-global-tools-for-developers-with-mark-rendle"),
        Rec("PODCAST", "Clean Architecture with Steve Smith — .NET Rocks!", "Ardalis on Clean Architecture in ASP.NET Core, DDD and separation of concerns — directly your Pencil stack.", "https://www.dotnetrocks.com/details/1538"),
        Rec("PODCAST", "Python Apps that Scale to Billions of Users — Talk Python To Me", "Architecture for scale, profiling and bottlenecks — DDIA-adjacent depth beyond language hype.", "https://talkpython.fm/episodes/show/312/python-apps-that-scale-to-billions-of-users"),
        Rec("PODCAST", "Everything in web dev is Amazing! — Syntax", "A decade of TypeScript, tooling and browser improvements, and why the modern web stack got good.", "http://syntax.fm/show/410/everything-in-web-dev-is-amazing"),
        Rec("PODCAST", "Revealing Your Unconscious: Part 1 — Hidden Brain", "Mahzarin Banaji and the hidden mental forces shaping thought, bias and culture.", "https://www.hiddenbrain.org/podcast/revealing-your-unconscious-part-1/"),
        Rec("PODCAST", "Beyond the 99% Invisible City — 99% Invisible", "Infrastructure, urbanism, geography and architecture: the hidden design systems inside everyday cities.", "https://99percentinvisible.org/episode/653-beyond-the-99-invisible-city/"),
        Rec("PODCAST", "Zoozve — Radiolab", "A child's poster, a quasi-moon of Venus, and how predictable the universe really is.", "https://radiolab.org/podcast/zoozve"),
        Rec("PODCAST", "The Suez Crisis: Anarchy in the Middle East (Part 1) — The Rest Is History", "Nasser, Eden and 1956: how nationalising the canal became an imperial crisis.", "https://podcasts.apple.com/gb/podcast/the-suez-crisis-anarchy-in-the-middle-east-part-1/id1537788786?i=1000797637731"),
        Rec("PODCAST", "Ordinary Language Philosophy — In Our Time", "Wittgenstein's later philosophy and what ordinary language reveals about meaning.", "https://www.bbc.co.uk/programmes/b03ggc19"),
        Rec("PODCAST", "Episode #001 - Ionian Pre-Socratic Philosophy — Philosophize This!", "Where philosophy starts: Thales, Heraclitus and Democritus replace myth with reason.", "https://www.philosophizethis.org/podcast/ionian-pre-socratic-philosophy-9r2x8"),
        Rec("PODCAST", "Ep. 764 - Dune: Part Two (GUEST: Vincenzo Natali) — The Filmcast", "A long, spoiler-sectioned review of Villeneuve's Dune: Part Two with a filmmaker guest.", "https://audioboom.com/posts/8468433-ep-764-dune-part-two-guest-vincenzo-natali"),
        Rec("PODCAST", "The Social Network — Blank Check", "Three hours on Fincher's tech-bro origin myth — film craft meets startup history.", "https://www.blankcheckpod.com/podcast-archives/the-social-network"),
        Rec("PODCAST", "Breaking up with perfectionism — WorkLife with Adam Grant", "Striving for excellence without the flawless-or-failure trap — useful for a depth-seeking builder.", "https://www.ted.com/talks/worklife_with_adam_grant_breaking_up_with_perfectionism"),
    )

    private val BOOKS = listOf(
        Rec("BOOK", "The Master and Margarita — Bulgakov", "You picked it before; if it's still waiting, tonight.", "https://openlibrary.org/works/OL676009W"),
        Rec("BOOK", "A Philosophy of Software Design — Ousterhout", "Short, sharp, changes how you split code.", "https://openlibrary.org/works/OL21221785W"),
        Rec("BOOK", "Designing Data-Intensive Applications — Kleppmann", "The depth book. One section at a time counts.", "https://dataintensive.net"),
        Rec("BOOK", "Use The Index, Luke — Markus Winand", "SQL indexing finally explained properly.", "https://use-the-index-luke.com"),
        Rec("BOOK", "Architecture Patterns with Python — Percival & Gregory", "DDD and ports/adapters by building, not theory.", "https://openlibrary.org/works/OL21661812W"),
        Rec("BOOK", "The Effective Engineer — Edmond Lau", "Leverage: doing the right work, not just more work.", "https://openlibrary.org/works/OL20006564W"),
        Rec("BOOK", "Make It Stick — Brown, Roediger, McDaniel", "How learning actually sticks. Retrieval over rereading.", "https://openlibrary.org/works/OL17879515W"),
        Rec("BOOK", "Grokking Algorithms — Aditya Bhargava", "Algorithms with pictures; a fast refresher.", "https://openlibrary.org/works/OL19546865W"),
        Rec("BOOK", "Domain-Driven Design Distilled — Vaughn Vernon", "DDD in 150 pages instead of 500.", "https://www.informit.com/store/domain-driven-design-distilled-9780134434421"),
        Rec("BOOK", "Notes from Underground — Dostoevsky", "Short, spiteful, unforgettable.", "https://openlibrary.org/works/OL21025633W"),
        Rec("BOOK", "The Death of Ivan Ilyich — Tolstoy", "100 pages that rearrange your priorities.", "https://openlibrary.org/works/OL267174W"),
        Rec("BOOK", "Pedro Páramo — Juan Rulfo", "A ghost town told in fragments. Very short.", "https://openlibrary.org/works/OL1731119W"),
        Rec("BOOK", "Invisible Cities — Italo Calvino", "Cities as poems; read three pages a night.", "https://openlibrary.org/works/OL15297W"),
        Rec("BOOK", "The Remains of the Day — Kazuo Ishiguro", "Quiet devastation, perfect control.", "https://openlibrary.org/works/OL59048W"),
        Rec("BOOK", "Butcher's Crossing — John Williams", "Same author as Stoner, same quiet devastation, out west.", "https://openlibrary.org/works/OL3511457W"),
        Rec("BOOK", "Meditations — Marcus Aurelius", "One paragraph each morning is enough.", "https://openlibrary.org/works/OL28521353W"),
        Rec("BOOK", "Man's Search for Meaning — Viktor Frankl", "Meaning under the worst conditions.", "https://openlibrary.org/works/OL1268413W"),
        Rec("BOOK", "Deep Work — Cal Newport", "The case for undistracted hours.", "https://openlibrary.org/works/OL17713267W"),
        Rec("BOOK", "Atomic Habits — James Clear", "Systems over goals; small and daily.", "https://openlibrary.org/works/OL17930368W"),
        Rec("BOOK", "The Pragmatic Programmer — Hunt & Thomas", "Craft advice that aged well.", "https://openlibrary.org/works/OL5748544W"),
        Rec("BOOK", "Refactoring — Martin Fowler", "Name the smell, apply the move.", "https://openlibrary.org/works/OL16551230W"),
    )

    private val STUFF = listOf(
        Rec("WATCH", "The Story of Mel", "The programmer folklore classic, five minutes.", "http://www.catb.org/jargon/html/story-of-mel.html"),
        Rec("WATCH", "Paul Graham — Maker's Schedule, Manager's Schedule", "Why one meeting can kill a day.", "https://paulgraham.com/makersschedule.html"),
        Rec("WATCH", "Joel Spolsky — Things You Should Never Do", "Never rewrite from scratch. Still true.", "https://www.joelonsoftware.com/2000/04/06/things-you-should-never-do-part-i/"),
        Rec("WATCH", "B-Tree vs B+Tree in Production Database Systems — Hussein Nasser", "How Postgres and MySQL actually store and index rows, and what B+Trees cost on disk — pure DDIA-adjacent depth.", "https://www.youtube.com/watch?v=a1Z40OC553Y"),
        Rec("WATCH", "Martin Fowler — Microservices trade-offs", "The honest costs list.", "https://martinfowler.com/articles/microservice-trade-offs.html"),
        Rec("WATCH", "Satoshi Kon - Editing Space & Time — Every Frame a Painting", "Tony Zhou on Kon's match cuts warping dreams, memory and reality — the classic film-form essay.", "https://www.youtube.com/watch?v=oz49vQwSoTE"),
        Rec("WATCH", "How to Stop Doing and Start Living — The Marginalian", "Attention as a devotional practice, via Mary Oliver and Margaret Renkl's Comfort of Crows.", "https://www.themarginalian.org/2025/01/04/the-comfort-of-crows/"),
        Rec("WATCH", "But what is a neural network? | Deep learning chapter 1 — 3Blue1Brown", "The network as plain math — neurons, weights and layers visualised, no buzzwords.", "https://www.youtube.com/watch?v=aircAruvnKk"),
        Rec("WATCH", "Designing robust and predictable APIs with idempotency — Stripe Engineering", "Idempotency keys and safe retries for exactly-once operations — directly useful for Ledger-style work.", "https://stripe.com/blog/idempotency"),
        Rec("WATCH", "The Netflix Simian Army — Netflix Tech Blog", "The 2011 post that introduced Chaos Monkey: fail in production on purpose to prove resilience.", "https://netflixtechblog.com/the-netflix-simian-army-16e57fbab116"),
        Rec("WATCH", "Floating Point Numbers — Computerphile", "Tom Scott on why floats can't do money — binary scientific notation and 0.1 + 0.2.", "https://www.youtube.com/watch?v=PZRI1IfStY0"),
        Rec("WATCH", "Computer latency: 1977-2017 — Dan Luu", "Measured proof modern computers feel slower than an Apple IIe, and where the latency bloat lives.", "https://danluu.com/input-lag"),
        Rec("WATCH", "The Illusion of Truth — Veritasium", "Cognitive ease: repetition makes falsehoods feel true — Kahneman in eight minutes.", "https://www.youtube.com/watch?v=cebFWOlx848"),
        Rec("WATCH", "A debugging manifesto — Julia Evans", "Inspect, don't squash: understand the bug before fixing it — depth over panic-patching.", "https://jvns.ca/blog/2022/12/08/a-debugging-manifesto/"),
        Rec("WATCH", "Optimistic Nihilism — Kurzgesagt", "No cosmic purpose handed down, so you get to dictate your own — freedom, not dread.", "https://www.youtube.com/watch?v=MBRqu0YOH14"),
        Rec("WATCH", "Resolve to Live a Deep Life — Cal Newport", "Train concentration, protect deep blocks, respect your attention like an athlete.", "https://calnewport.com/resolve-to-live-a-deep-life/"),
        Rec("WATCH", "Passengers, Rearranged — Nerdwriter", "Re-cutting one film from the other lead's POV turns melodrama into a thriller.", "https://www.youtube.com/watch?v=Gksxu-yeWcU"),
        Rec("WATCH", "Why Procrastinators Procrastinate — Wait But Why", "Meet the Instant Gratification Monkey, the Dark Playground, and the Panic Monster.", "https://waitbutwhy.com/2013/10/why-procrastinators-procrastinate.html"),
        Rec("WATCH", "The Rules for Rulers — CGP Grey", "No ruler rules alone: power is keys, treasure, and who you must keep loyal.", "https://www.youtube.com/watch?v=rStL7niR7gs"),
        Rec("WATCH", "Set Boundaries (Chapter 3) — Basecamp Shape Up", "Appetite over estimates: fixed time, variable scope, before you shape anything.", "https://basecamp.com/shapeup/1.2-chapter-03"),
        Rec("WATCH", "Lies on the London Underground — Tom Scott", "A 2.5-minute classic on how signage and maps quietly steer crowds.", "https://www.youtube.com/watch?v=IrHRQSm6LIs"),
    )
}

/** Morning quote notification: inexact daily alarm at 09:00, rescheduled on boot and after each firing. */
object QuoteAlarm {
    private const val CHANNEL = "quote_v1"
    private const val ID = 5
    private const val HOUR = 9

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val zone = ZoneId.systemDefault()
        var at = LocalDate.now().atTime(LocalTime.of(HOUR, 0)).atZone(zone)
        if (at.toInstant().toEpochMilli() <= System.currentTimeMillis()) at = at.plusDays(1)
        val pi = PendingIntent.getBroadcast(
            ctx, 7, Intent(ctx, QuoteReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Inexact on purpose: no exact-alarm permission, and a quote can drift a few minutes.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pi)
    }

    fun post(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Daily quote", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "One inspirational quote each morning"; setShowBadge(false)
        })
        val q = Daily.quote()
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Today's quote")
            .setContentText(q.text)
            .setStyle(Notification.BigTextStyle().bigText("${q.text}\n— ${q.author}"))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(ID, n) }
    }
}

class QuoteReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent?) {
        QuoteAlarm.post(ctx)
        QuoteAlarm.schedule(ctx)
    }
}
