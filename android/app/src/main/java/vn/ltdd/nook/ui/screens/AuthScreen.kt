package vn.ltdd.nook.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.ltdd.nook.R
import vn.ltdd.nook.data.AuthResult
import vn.ltdd.nook.data.ChatRepository
import vn.ltdd.nook.data.PhoneNumbers
import vn.ltdd.nook.data.Usernames
import vn.ltdd.nook.ui.components.ButtonTone
import vn.ltdd.nook.ui.components.IconCircle
import vn.ltdd.nook.ui.components.MeshBackground
import vn.ltdd.nook.ui.components.NookButton
import vn.ltdd.nook.ui.components.NookField
import vn.ltdd.nook.ui.components.NookIcons
import vn.ltdd.nook.ui.components.UsernameField
import vn.ltdd.nook.ui.components.pressable
import vn.ltdd.nook.ui.theme.Nook

data class AuthState(
    val signUp: Boolean = false,
    val name: String = "",
    val username: String = "",
    val phone: String = "",
    val password: String = "",
    @param:StringRes val nameError: Int? = null,
    @param:StringRes val usernameError: Int? = null,
    @param:StringRes val phoneError: Int? = null,
    @param:StringRes val passwordError: Int? = null,
    @param:StringRes val formError: Int? = null,
    val loading: Boolean = false,
)

class AuthViewModel(private val repository: ChatRepository, signUp: Boolean) : ViewModel() {
    private val _state = MutableStateFlow(AuthState(signUp = signUp))
    val state: StateFlow<AuthState> = _state.asStateFlow()

    fun onName(v: String) = _state.update { it.copy(name = v, nameError = null, formError = null) }
    fun onUsername(v: String) =
        _state.update { it.copy(username = v.filterNot(Char::isWhitespace).take(Usernames.MAX_LENGTH + 1), usernameError = null, formError = null) }
    fun onPhone(v: String) = _state.update { it.copy(phone = v.filter { c -> c.isDigit() || c in "+ ." }.take(16), phoneError = null, formError = null) }
    fun onPassword(v: String) = _state.update { it.copy(password = v, passwordError = null, formError = null) }
    fun toggleMode() = _state.update { AuthState(signUp = !it.signUp, phone = it.phone) }

    /** Validates input on the client; returns true when everything is valid. */
    fun validate(): Boolean {
        val s = _state.value
        val nameError = if (s.signUp && s.name.isBlank()) R.string.error_name_empty else null
        // Optional: left empty, the back end makes one from the name.
        val usernameError = if (s.signUp && s.username.isNotEmpty() && Usernames.normalize(s.username) == null) R.string.error_username_invalid else null
        val phoneError = if (!PhoneNumbers.isValidVn(s.phone)) R.string.error_phone_invalid else null
        val passwordError = if (s.password.length < 6) R.string.error_password_short else null
        _state.update { it.copy(nameError = nameError, usernameError = usernameError, phoneError = phoneError, passwordError = passwordError) }
        return nameError == null && usernameError == null && phoneError == null && passwordError == null
    }

    fun submit() {
        if (_state.value.loading || !validate()) return
        val s = _state.value
        _state.update { it.copy(loading = true, formError = null) }
        viewModelScope.launch {
            val result = if (s.signUp) repository.signUp(s.name, s.phone, s.password, s.username) else repository.signIn(s.phone, s.password)
            if (result == AuthResult.InvalidUsername || result == AuthResult.UsernameTaken) {
                val error = if (result == AuthResult.UsernameTaken) R.string.error_username_taken else R.string.error_username_invalid
                _state.update { it.copy(loading = false, usernameError = error) }
                return@launch
            }
            val error = when (result) {
                is AuthResult.Success, AuthResult.InvalidUsername, AuthResult.UsernameTaken -> null
                AuthResult.InvalidPhone -> R.string.error_phone_invalid
                AuthResult.WrongCredentials -> R.string.error_wrong_credentials
                AuthResult.PhoneTaken -> R.string.error_phone_taken
                AuthResult.NetworkError -> R.string.error_network
            }
            _state.update { it.copy(loading = false, formError = error) }
        }
    }
}

@Composable
fun AuthScreen(viewModel: AuthViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize().background(Nook.Ink)) {
        MeshBackground(Modifier.fillMaxWidth().height(340.dp), intensity = 0.38f)
        Box(
            Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color.Transparent, Nook.Ink))),
        )
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            val wide = maxWidth > 600.dp
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
                    IconCircle(NookIcons.ArrowLeft, stringResource(R.string.back), onBack)
                }
                if (wide) {
                    // Landscape: heading on the left, form on the right, so nothing needs scrolling.
                    Row(Modifier.fillMaxSize().padding(horizontal = 40.dp), horizontalArrangement = Arrangement.spacedBy(56.dp)) {
                        AuthHeading(state.signUp, Modifier.weight(1f).padding(top = 24.dp))
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                            AuthForm(state, viewModel)
                        }
                    }
                } else {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp),
                    ) {
                        Spacer(Modifier.height(40.dp))
                        AuthHeading(state.signUp)
                        Spacer(Modifier.height(36.dp))
                        AuthForm(state, viewModel)
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthHeading(signUp: Boolean, modifier: Modifier = Modifier) {
    AnimatedContent(signUp, modifier, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "authHeading") { up ->
        Column {
            Text(
                stringResource(if (up) R.string.auth_signup_title else R.string.auth_signin_title),
                style = MaterialTheme.typography.displayMedium,
                color = Nook.Bone,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(if (up) R.string.auth_signup_body else R.string.auth_signin_body),
                style = MaterialTheme.typography.bodyLarge,
                color = Nook.Mist,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
    }
}

@Composable
private fun AuthForm(state: AuthState, viewModel: AuthViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        AnimatedVisibility(state.signUp) {
            NookField(
                value = state.name,
                onValueChange = viewModel::onName,
                label = stringResource(R.string.label_display_name),
                placeholder = stringResource(R.string.hint_name),
                error = state.nameError?.let { stringResource(it) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
        }
        AnimatedVisibility(state.signUp) {
            UsernameField(
                value = state.username,
                onValueChange = viewModel::onUsername,
                label = stringResource(R.string.label_username_optional),
                error = state.usernameError?.let { stringResource(it) },
            )
        }
        NookField(
            value = state.phone,
            onValueChange = viewModel::onPhone,
            label = stringResource(R.string.label_phone),
            placeholder = stringResource(R.string.hint_phone),
            error = state.phoneError?.let { stringResource(it) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
            leading = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("VN", style = MaterialTheme.typography.labelMedium, color = Nook.Bone)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.width(1.dp).height(18.dp).background(Nook.Line))
                }
            },
        )
        NookField(
            value = state.password,
            onValueChange = viewModel::onPassword,
            label = stringResource(R.string.label_password),
            password = true,
            error = state.passwordError?.let { stringResource(it) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { viewModel.submit() }),
        )
        AnimatedVisibility(state.formError != null) {
            Text(
                state.formError?.let { stringResource(it) }.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = Nook.Danger,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Nook.Danger.copy(alpha = 0.1f))
                    .border(1.dp, Nook.Danger.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                    .padding(14.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            NookButton(
                text = if (state.loading) "" else stringResource(R.string.action_continue),
                onClick = viewModel::submit,
                modifier = Modifier.fillMaxWidth(),
                tone = ButtonTone.Light,
                enabled = !state.loading,
            )
            if (state.loading) CircularProgressIndicator(color = Nook.Ink, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        }
        Text(
            stringResource(if (state.signUp) R.string.auth_to_signin else R.string.auth_to_signup),
            style = MaterialTheme.typography.titleSmall,
            color = Nook.Bone,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(12.dp))
                .pressable(onClick = viewModel::toggleMode)
                .padding(10.dp),
        )
        if (!state.signUp && vn.ltdd.nook.BuildConfig.SHOW_DEMO_HINT) {
            Text(
                stringResource(R.string.auth_demo_hint),
                style = MaterialTheme.typography.bodySmall,
                color = Nook.Mist,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
