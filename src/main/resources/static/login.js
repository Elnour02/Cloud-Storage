const passwordInput = document.getElementById("password-field");
const passwordToggle = document.getElementById("password-toggle");
const passwordHiddenIcon = document.getElementById("password-hidden-icon");
const passwordVisibleIcon = document.getElementById("password-visible-icon");
const confirmPasswordInput = document.getElementById("confirm-password-field");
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
    confirmPasswordInput.hidden = !isRegisterMode;
    rememberMeRow.hidden = isRegisterMode;
    passwordInput.autocomplete = isRegisterMode ? "new-password" : "current-password";
    authSwitchPrompt.textContent = isRegisterMode ? "Already have an account?" : "Don't have an account?";
    authSwitchLink.textContent = isRegisterMode ? "Login" : "Register";
    authSwitchLink.href = isRegisterMode ? "#login" : "#register";
}

window.addEventListener("hashchange", updateAuthMode);
updateAuthMode();