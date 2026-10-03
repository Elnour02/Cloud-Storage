const passwordInput = document.getElementById("password-field");
const passwordToggle = document.getElementById("password-toggle");
const passwordHiddenIcon = document.getElementById("password-hidden-icon");
const passwordVisibleIcon = document.getElementById("password-visible-icon");
const confirmPasswordInput = document.getElementById("confirm-password-field");
const confirmPasswordWrapper = document.getElementById("confirm-password-field-wrapper");
const passwordSpaceMessage = document.getElementById("password-space-message");
const confirmPasswordSpaceMessage = document.getElementById("confirm-password-space-message");
const passwordLengthMessage = document.getElementById("password-length-message");
const confirmPasswordLengthMessage = document.getElementById("confirm-password-length-message");
const passwordMatchMessage = document.getElementById("password-match-message");
const rememberMeRow = document.getElementById("remember-me-row");
const authHeader = document.querySelector("#login-header h2");
const authButton = document.getElementById("login-button");
const authSwitchPrompt = document.getElementById("auth-switch-prompt");
const authSwitchLink = document.getElementById("auth-switch-link");

passwordToggle.addEventListener("click", () => {
    const isVisible = passwordInput.type === "password";
    const label = isVisible ? "Hide password" : "Show password";

    passwordInput.type = isVisible ? "text" : "password";
    confirmPasswordInput.type = isVisible ? "text" : "password";
    passwordToggle.setAttribute("aria-label", label);
    passwordToggle.title = label;
    passwordToggle.classList.toggle("is-visible", isVisible);
});

function updateAuthMode() {
    const isRegisterMode = window.location.hash === "#register";

    authHeader.textContent = isRegisterMode ? "Register" : "Log in";
    authButton.textContent = isRegisterMode ? "Register" : "Log in";
    document.title = isRegisterMode ? "Register" : "Login";
    confirmPasswordWrapper.hidden = !isRegisterMode;
    rememberMeRow.hidden = isRegisterMode;
    passwordInput.autocomplete = isRegisterMode ? "new-password" : "current-password";
    authSwitchPrompt.textContent = isRegisterMode ? "Already have an account?" : "Don't have an account?";
    authSwitchLink.textContent = isRegisterMode ? "Login" : "Register";
    authSwitchLink.href = isRegisterMode ? "#login" : "#register";
    updatePasswordValidation();
}

function updatePasswordValidation() {
    const passwordTooLong = passwordInput.value.length > 25;
    const confirmPasswordTooLong = confirmPasswordInput.value.length > 25;
    const passwordsDontMatch = passwordInput.value.length > 0
        && confirmPasswordInput.value.length > 0
        && passwordInput.value !== confirmPasswordInput.value;

    passwordLengthMessage.hidden = !passwordTooLong;
    confirmPasswordLengthMessage.hidden = !confirmPasswordTooLong;
    passwordMatchMessage.hidden = !passwordsDontMatch;
    passwordInput.setAttribute("aria-invalid", String((passwordTooLong)));
    confirmPasswordInput.setAttribute("aria-invalid", String((confirmPasswordTooLong || passwordsDontMatch)));
    authButton.disabled = passwordTooLong || confirmPasswordTooLong || passwordsDontMatch;
}

passwordInput.addEventListener("input", updatePasswordValidation);
confirmPasswordInput.addEventListener("input", updatePasswordValidation);

window.addEventListener("hashchange", updateAuthMode);
updateAuthMode();