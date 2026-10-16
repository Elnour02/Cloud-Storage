const pageContent = document.querySelector(".page-content");
const panelToggle = document.querySelector(".panel-toggle");
const modeButtons = document.querySelectorAll(".side-panel-button");
const currentBreadcrumb = document.querySelector(".breadcrumbs [aria-current='page'] .breadcrumb-link");
const narrowViewport = window.matchMedia("(max-width: 800px)");

if (
    !(pageContent instanceof HTMLElement) ||
    !(panelToggle instanceof HTMLButtonElement) ||
    modeButtons.length !== 2 ||
    !(currentBreadcrumb instanceof HTMLButtonElement)
) {
    throw new Error("The left-panel toggle could not be initialized.");
}

const setPanelHidden = (isHidden) => {
    pageContent.classList.toggle("panel-hidden", isHidden);
    panelToggle.setAttribute("aria-expanded", String(!isHidden));
    panelToggle.setAttribute("aria-label", isHidden ? "Show left panel" : "Hide left panel");
};

setPanelHidden(narrowViewport.matches);

panelToggle.addEventListener("click", () => {
    setPanelHidden(!pageContent.classList.contains("panel-hidden"));
});

narrowViewport.addEventListener("change", (event) => {
    setPanelHidden(event.matches);
});

modeButtons.forEach((button) => {
    button.addEventListener("click", () => {
        modeButtons.forEach((modeButton) => {
            const isActive = modeButton === button;
            modeButton.classList.toggle("is-active", isActive);
            modeButton.setAttribute("aria-pressed", String(isActive));
        });

        const label = button.querySelector("span");
        if (!(label instanceof HTMLSpanElement) || !button.dataset.section) {
            throw new Error("The selected section has no valid label or identifier.");
        }
        currentBreadcrumb.textContent = label.textContent;
        currentBreadcrumb.dataset.section = button.dataset.section;
    });
});

currentBreadcrumb.addEventListener("click", () => {
    const targetButton = Array.from(modeButtons).find(
        (button) => button.dataset.section === currentBreadcrumb.dataset.section
    );
    if (!(targetButton instanceof HTMLButtonElement)) {
        throw new Error("The displayed directory does not match a section.");
    }
    targetButton.click();
});