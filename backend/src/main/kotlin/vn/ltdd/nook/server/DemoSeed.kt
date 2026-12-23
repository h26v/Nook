package vn.ltdd.nook.server

import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Creates the demo accounts used in the presentation (same people as the app's FakeChatRepository).
 * Runs only when SEED_DEMO=true and does nothing if the demo account already exists.
 * Every demo account uses the password 123456.
 */
class DemoSeed(private val db: Db, private val service: ChatService) {
    private val log = LoggerFactory.getLogger(DemoSeed::class.java)

    suspend fun run() {
        val exists = db.query { Users.selectAll().where { Users.phone eq DEMO_PHONE }.any() }
        if (exists) return

        val people = listOf(
            // Usernames are made from the names: hoangduong, nguyenminhanh, tranbaongoc, ...
            Triple("Hoàng Dương", DEMO_PHONE, "Android dev, thích cà phê sữa đá."),
            Triple("Nguyễn Minh Anh", "+84912345678", "Đang chạy deadline"),
            Triple("Trần Bảo Ngọc", "+84987654321", "Thiết kế giao diện"),
            Triple("Lê Quốc Huy", "+84933221100", "Back end, Ktor, Postgres"),
            Triple("Phạm Thu Hà", "+84977001122", ""),
            Triple("Võ Gia Bảo", "+84966554433", "Tester bất đắc dĩ"),
            // Not a friend of the demo account: used to demo "find someone and send a friend request".
            Triple("Hồ Ngọc Trâm", "+84888999000", "Mới dùng Nook"),
            // Has asked the demo account to be friends.
            Triple("Phan Nhật Nam", "+84399887766", "Bạn cùng lớp"),
        ).map { (name, phone, bio) ->
            val user = service.signUp(name, phone, PASSWORD)
            if (bio.isNotEmpty()) service.updateProfile(UUID.fromString(user.id), null, bio)
            UUID.fromString(user.id)
        }
        val (me, anh, ngoc, huy, ha, bao) = people
        val nam = people.last()

        suspend fun say(conv: String, from: UUID, text: String) {
            service.send(UUID.fromString(conv), from, UUID.randomUUID().toString(), MessageBodyDto.Text(text))
        }

        // The demo account found its friends by phone number.
        val phones = db.query { Users.selectAll().associate { it[Users.id] to it[Users.phone] } }
        for (friend in listOf(anh, ngoc, huy, ha, bao)) {
            service.requestFriend(me, friend, phones[friend])
            service.acceptFriend(friend, me)
        }
        suspend fun openDirect(other: UUID) = service.openDirect(me, other)

        val withAnh = openDirect(anh).id
        say(withAnh, anh, "Tối nay nhóm mình chốt màn hình chat nhé?")
        say(withAnh, me, "Ok, mình đang làm phần bubble với thanh nhập tin.")
        say(withAnh, anh, "Mai 9h demo thử với thầy được không?")

        val team = service.createGroup(me, "Đồ án LTDD", listOf(anh, huy, bao)).id
        say(team, huy, "API đăng nhập bằng số điện thoại xong rồi, trả JWT.")
        say(team, bao, "Mình viết unit test cho PhoneNumbers luôn.")
        say(team, me, "Tuyệt. Mình nối giao diện vào repository sau.")

        val withNgoc = openDirect(ngoc).id
        say(withNgoc, me, "Bảng màu mới ổn chưa Ngọc?")
        say(withNgoc, ngoc, "Ember trên nền mực nhìn sang lắm. Giữ nhé.")

        openDirect(ha)
        service.requestFriend(nam, me)
        log.info("Seeded demo data: sign in with 0901 234 567 / $PASSWORD")
    }

    private operator fun <T> List<T>.component6(): T = this[5]

    companion object {
        const val DEMO_PHONE = "+84901234567"
        const val PASSWORD = "123456"
    }
}
