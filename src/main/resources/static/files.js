const pageContent = document.querySelector(".page-content");
const panelToggle = document.querySelector(".panel-toggle");
const userAvatar = document.querySelector(".user-avatar");
const newButton = document.querySelector(".new-button");
const newMenu = document.querySelector(".new-menu");
const newFolderButton = document.querySelector(".new-folder-option");
const createFolderDialog = document.querySelector(".create-folder-dialog");
const folderNameInput = document.querySelector(".folder-name-input");
const modeButtons = document.querySelectorAll(".side-panel-button");
const currentBreadcrumb = document.querySelector(".breadcrumbs [aria-current='page'] .breadcrumb-link");
const fileBrowser = document.querySelector(".file-browser");
const fileListBody = document.querySelector(".file-list-body");
const narrowViewport = window.matchMedia("(max-width: 800px)");

if (
    !(pageContent instanceof HTMLElement) ||
    !(panelToggle instanceof HTMLButtonElement) ||
    !(userAvatar instanceof HTMLButtonElement) ||
    !(newButton instanceof HTMLButtonElement) ||
    !(newMenu instanceof HTMLElement) ||
    !(newFolderButton instanceof HTMLButtonElement) ||
    !(createFolderDialog instanceof HTMLDialogElement) ||
    !(folderNameInput instanceof HTMLInputElement) ||
    modeButtons.length !== 2 ||
    !(currentBreadcrumb instanceof HTMLButtonElement) ||
    !(fileBrowser instanceof HTMLElement) ||
    !(fileListBody instanceof HTMLElement)
) {
    throw new Error("The left-panel toggle could not be initialized");
}

let currentSection = "all-files";

function setNewMenuOpen(isOpen) {
    newMenu.hidden = !isOpen;
    newButton.setAttribute("aria-expanded", String(isOpen));
}

newButton.addEventListener("click", () => {
    setNewMenuOpen(newMenu.hidden);
});

newFolderButton.addEventListener("click", () => {
    setNewMenuOpen(false);
    createFolderDialog.showModal();
    folderNameInput.focus();
});

document.addEventListener("click", (event) => {
    if (event.target instanceof Node && !newButton.parentElement?.contains(event.target))
        setNewMenuOpen(false);
});

document.addEventListener("keydown", (event) => {
    if (event.key === "Escape" && !newMenu.hidden) {
        setNewMenuOpen(false);
        newButton.focus();
    }
});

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

        if (!(label instanceof HTMLSpanElement) || !button.dataset.section)
            throw new Error("The selected section has no valid label or identifier");

        currentSection = button.dataset.section;
        currentBreadcrumb.textContent = label.textContent;
        currentBreadcrumb.dataset.section = button.dataset.section;
        fileBrowser.classList.toggle("shared-files-view", currentSection === "shared-with-you");

        if (currentSection === "all-files")
            loadFiles();
        else if (currentSection === "shared-with-you")
            showFileListMessage("Content shared with you will be shown here");
    });
});

currentBreadcrumb.addEventListener("click", () => {
    const targetButton = Array.from(modeButtons).find(
        (button) => button.dataset.section === currentBreadcrumb.dataset.section
    );

    if (!(targetButton instanceof HTMLButtonElement))
        throw new Error("The displayed directory does not match a section");
    
    targetButton.click();
});

async function loadCurrentUser() {
    try {
        const response = await fetch("/api/user/me/username");
        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok)
            throw new Error(`User request failed with status ${response.status}`);

        const user = await response.json();
        if (typeof user.username !== "string" || user.username.length === 0)
            throw new Error("The user response did not contain a valid username");

        const initial = Array.from(user.username)[0].toLocaleUpperCase();
        userAvatar.textContent = initial;
        userAvatar.setAttribute("aria-label", `Current user: ${user.username}`);
        userAvatar.title = user.username;
    }
    catch (error) {
        console.error("Unable to load current user:", error);
    }
}

function formatFileSize(size, isDirectory) {
    if (isDirectory)
        return "—";
    if (size < 1024)
        return `${size} B`;
    if (size < 1024 * 1024)
        return `${(size / 1024).toFixed(1)} KB`;
    if (size < 1024 * 1024 * 1024)
        return `${(size / (1024 * 1024)).toFixed(1)} MB`;
    return `${(size / (1024 * 1024 * 1024)).toFixed(1)} GB`;
}

function createFileRow(file) {
    const row = document.createElement("div");
    row.className = "file-row";
    row.setAttribute("role", "row");

    const nameCell = document.createElement("span");
    nameCell.className = "file-name";
    nameCell.setAttribute("role", "cell");

    const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    icon.setAttribute("viewBox", "0 0 24 24");
    icon.setAttribute("aria-hidden", "true");
    icon.classList.add("item-icon", file.isDirectory ? "folder-icon" : "file-icon");

    const iconPath = document.createElementNS("http://www.w3.org/2000/svg", "path");
    iconPath.setAttribute(
        "d",
        file.isDirectory
            ? "M3 6.5A1.5 1.5 0 0 1 4.5 5h5l2 2h8A1.5 1.5 0 0 1 21 8.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 17.5z"
            : "M6 3h8l5 5v13H6z"
    );
    icon.append(iconPath);

    const fileName = document.createElement("span");
    fileName.textContent = file.name;
    nameCell.append(icon, fileName);

    const modifiedCell = document.createElement("span");
    modifiedCell.className = "file-detail";
    modifiedCell.setAttribute("role", "cell");
    const modifiedAt = new Date(file.modifiedAt);
    modifiedCell.textContent = Number.isNaN(modifiedAt.getTime()) ? "Unknown" : new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(modifiedAt);

    const sizeCell = document.createElement("span");
    sizeCell.className = "file-detail";
    sizeCell.setAttribute("role", "cell");
    sizeCell.textContent = formatFileSize(file.size, file.isDirectory);

    row.append(nameCell, modifiedCell, sizeCell);
    return row;
}

function showFileListMessage(message) {
    const messageElement = document.createElement("p");
    messageElement.className = "file-list-message";
    messageElement.setAttribute("role", "status");
    messageElement.textContent = message;
    fileListBody.replaceChildren(messageElement);
}

async function loadFiles() {
    try {
        const response = await fetch("/api/files");
        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok)
            throw new Error(`File request failed with status ${response.status}`);

        const files = await response.json();
        if (!Array.isArray(files))
            throw new Error("The file list response was not an array");

        const rows = files.map((file) => {
            if (
                typeof file.name !== "string" ||
                typeof file.size !== "number" ||
                typeof file.isDirectory !== "boolean" ||
                typeof file.modifiedAt !== "string"
            ) {
                throw new Error("The file list response contained an invalid item");
            }
            return createFileRow(file);
        });

        if (currentSection !== "all-files")
            return;

        fileListBody.replaceChildren();

        if (rows.length === 0) {
            showFileListMessage("There are no files here, create new folder or upload content");
            return;
        }

        fileListBody.append(...rows);
    }
    catch (error) {
        if (currentSection !== "all-files")
            return;

        console.error("Unable to load user files:", error);
        showFileListMessage("Unable to load files, please try again later");
    }
}

loadCurrentUser();
loadFiles();