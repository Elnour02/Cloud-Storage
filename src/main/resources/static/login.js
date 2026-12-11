const usernameInput = document.getElementById("username-field");
const usernameValidationMessage = document.getElementById("username-validation-message");
const passwordInput = document.getElementById("password-field");
const passwordToggle = document.getElementById("password-toggle");
const passwordHiddenIcon = document.getElementById("password-hidden-icon");
const passwordVisibleIcon = document.getElementById("password-visible-icon");
const confirmPasswordInput = document.getElementById("confirm-password-field");
const confirmPasswordWrapper = document.getElementById("confirm-password-field-wrapper");
const passwordLengthMessage = document.getElementById("password-length-message");
const confirmPasswordLengthMessage = document.getElementById("confirm-password-length-message");
const passwordMatchMessage = document.getElementById("password-match-message");
const authHeader = document.querySelector("#login-header h2");
const authButton = document.getElementById("login-button");
const authSwitchPrompt = document.getElementById("auth-switch-prompt");
const authSwitchLink = document.getElementById("auth-switch-link");
const loginForm = document.getElementById("login-form");
const loginErrorMessage = document.getElementById("login-error-message");
const rememberMeInput = document.getElementById("remember-me");

function updateAuthMode() {
    const isRegisterMode = window.location.hash === "#register";

    authHeader.textContent = isRegisterMode ? "Register" : "Log in";
    authButton.textContent = isRegisterMode ? "Register" : "Log in";
    document.title = isRegisterMode ? "Register" : "Login";
    confirmPasswordWrapper.hidden = !isRegisterMode;
    passwordInput.autocomplete = isRegisterMode ? "new-password" : "current-password";
    authSwitchPrompt.textContent = isRegisterMode ? "Already have an account?" : "Don't have an account?";
    authSwitchLink.textContent = isRegisterMode ? "Login" : "Register";
    authSwitchLink.href = isRegisterMode ? "#login" : "#register";
    updateInputValidation();
}

function updateInputValidation() {
    loginErrorMessage.hidden = true;
    loginErrorMessage.textContent = "";

    const isRegisterMode = window.location.hash === "#register";
    const usernameEmpty = usernameInput.value.length === 0;
    const usernameTooShort = isRegisterMode && !usernameEmpty && Array.from(usernameInput.value).length < 3;
    const usernameInvalid = isRegisterMode && !usernameEmpty
        && (!/^[\p{L}0-9_-]+$/u.test(usernameInput.value) || Array.from(usernameInput.value).length > 20);
    const passwordEmpty = passwordInput.value.length === 0;
    const confirmPasswordEmpty = confirmPasswordInput.value.length === 0;
    const passwordTooShort = isRegisterMode && !passwordEmpty && passwordInput.value.length < 8;
    const confirmPasswordTooShort = isRegisterMode && !confirmPasswordEmpty && confirmPasswordInput.value.length < 8;
    const passwordsDontMatch = isRegisterMode
        && passwordInput.value.length > 0
        && confirmPasswordInput.value.length > 0
        && passwordInput.value !== confirmPasswordInput.value;

    usernameValidationMessage.hidden = !(usernameTooShort || usernameInvalid);
    usernameValidationMessage.textContent = usernameTooShort
        ? "Username must be at least 3 characters"
        : "Username may only contain letters, numbers, underscores, and hyphens";
    passwordLengthMessage.hidden = !passwordTooShort;
    confirmPasswordLengthMessage.hidden = !confirmPasswordTooShort;
    passwordMatchMessage.hidden = !passwordsDontMatch;
    usernameInput.setAttribute("aria-invalid", String(usernameTooShort || usernameInvalid));
    passwordInput.setAttribute("aria-invalid", String(passwordTooShort || passwordsDontMatch));
    confirmPasswordInput.setAttribute("aria-invalid", String(confirmPasswordTooShort || passwordsDontMatch));
    authButton.disabled = isRegisterMode
        && (usernameEmpty 
            || usernameTooShort 
            || usernameInvalid 
            || passwordEmpty 
            || passwordTooShort 
            || confirmPasswordEmpty 
            || confirmPasswordTooShort 
            || passwordsDontMatch);
}

passwordToggle.addEventListener("click", () => {
    const isVisible = passwordInput.type === "password";
    const label = isVisible ? "Hide password" : "Show password";

    passwordInput.type = isVisible ? "text" : "password";
    confirmPasswordInput.type = isVisible ? "text" : "password";
    passwordToggle.setAttribute("aria-label", label);
    passwordToggle.title = label;
    passwordToggle.classList.toggle("is-visible", isVisible);
});

loginForm.addEventListener("submit", async (event) => {
    event.preventDefault();

    const isRegisterMode = window.location.hash === "#register";

    const username = usernameInput.value;
    const password = passwordInput.value;

    try {
        const response = await fetch(isRegisterMode ? "/api/auth/register" : "/api/auth/login", {
            method: "POST",
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({
                username: username,
                password: password,
                ...(isRegisterMode ? { confirmPassword: confirmPasswordInput.value } : {}),
                rememberMe: rememberMeInput.checked
            })
        });
        console.log(`${isRegisterMode ? "Register" : "Login"} response status:`, response.status);

        if (response.ok) {
            window.location.href = "/files";
        }
        else if (isRegisterMode && response.status === 409) {
            const errorMessage = await response.text();
            if (errorMessage === "Username already exists") {
                loginErrorMessage.textContent = errorMessage;
                loginErrorMessage.hidden = false;
                usernameInput.setAttribute("aria-invalid", "true");
            }
        }
        else if (!isRegisterMode) {
            loginErrorMessage.textContent = await response.text();
            loginErrorMessage.hidden = false;
            usernameInput.setAttribute("aria-invalid", "true");
            passwordInput.setAttribute("aria-invalid", "true");
        }
    }
    catch (error) {
        console.error("Authentication request error:", error);
        loginErrorMessage.textContent = error instanceof TypeError ? "Network error while authenticating" : "Unable to complete authentication request";
        loginErrorMessage.hidden = false;
    }
});

usernameInput.addEventListener("input", updateInputValidation);
passwordInput.addEventListener("input", updateInputValidation);
confirmPasswordInput.addEventListener("input", updateInputValidation);

window.addEventListener("hashchange", updateAuthMode);
updateAuthMode();