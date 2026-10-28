const pageContent = document.querySelector(".page-content");
const panelToggle = document.querySelector(".panel-toggle");
const userAvatar = document.querySelector(".user-avatar");
const newButton = document.querySelector(".new-button");
const newMenu = document.querySelector(".new-menu");
const newFolderButton = document.querySelector(".new-folder-option");
const createFolderDialog = document.querySelector(".create-folder-dialog");
const createFolderForm = document.querySelector(".create-folder-form");
const folderNameInput = document.querySelector(".folder-name-input");
const folderErrorMessage = document.querySelector(".folder-error-message");
const cancelFolderButton = document.querySelector(".dialog-cancel-button");
const createFolderSubmitButton = document.querySelector(".dialog-create-button");
const modeButtons = document.querySelectorAll(".side-panel-button");
const breadcrumbs = document.querySelector(".breadcrumbs");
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
    !(createFolderForm instanceof HTMLFormElement) ||
    !(folderNameInput instanceof HTMLInputElement) ||
    !(folderErrorMessage instanceof HTMLParagraphElement) ||
    !(cancelFolderButton instanceof HTMLButtonElement) ||
    !(createFolderSubmitButton instanceof HTMLButtonElement) ||
    modeButtons.length !== 2 ||
    !(breadcrumbs instanceof HTMLOListElement) ||
    !(fileBrowser instanceof HTMLElement) ||
    !(fileListBody instanceof HTMLElement)
) {
    throw new Error("The left-panel toggle could not be initialized");
}

let currentSection = "all-files";
let currentPathSegments = getPathSegmentsFromLocation();

function getPathSegmentsFromLocation() {
    const pathname = window.location.pathname;
    if (pathname === "/files" || pathname === "/files/")
        return [];
    if (!pathname.startsWith("/files/"))
        return [];

    try {
        return pathname.slice("/files/".length).split("/").map((encodedSegment) => {
            const separatorIndex = encodedSegment.lastIndexOf("~");
            if (separatorIndex <= 0)
                throw new Error("A folder path segment is missing its ID");

            const name = decodeURIComponent(encodedSegment.slice(0, separatorIndex));
            const id = encodedSegment.slice(separatorIndex + 1);
            if (name.length === 0 || !/^[1-9]\d*$/.test(id))
                throw new Error("A folder path segment is invalid");

            return { name, id };
        });
    }
    catch (error) {
        console.error("Unable to read the current file path:", error);
        return [];
    }
}

function getBrowserPath(segments) {
    return `/files${segments.map((segment) => `/${encodeURIComponent(segment.name)}~${segment.id}`).join("")}`;
}

function renderBreadcrumbs() {
    if (currentSection === "shared-with-you") {
        const item = document.createElement("li");
        item.setAttribute("aria-current", "page");

        const label = document.createElement("span");
        label.className = "breadcrumb-current";
        label.textContent = "Shared with you";
        item.append(label);
        breadcrumbs.replaceChildren(item);
        return;
    }

    const entries = [
        { name: "All files", path: [] },
        ...currentPathSegments.map((segment, index) => ({
            name: segment.name,
            path: currentPathSegments.slice(0, index + 1)
        }))
    ];

    breadcrumbs.replaceChildren(...entries.map((entry, index) => {
        const item = document.createElement("li");
        const button = document.createElement("button");
        button.className = "breadcrumb-link";
        button.type = "button";
        button.textContent = entry.name;
        button.addEventListener("click", () => navigateToPath(entry.path));
        if (index === entries.length - 1)
            item.setAttribute("aria-current", "page");
        item.append(button);
        return item;
    }));
}

function navigateToPath(segments, updateHistory = true) {
    currentSection = "all-files";
    currentPathSegments = segments;
    modeButtons.forEach((button) => {
        const isActive = button.dataset.section === "all-files";
        button.classList.toggle("is-active", isActive);
        button.setAttribute("aria-pressed", String(isActive));
    });
    fileBrowser.classList.remove("shared-files-view");

    const browserPath = getBrowserPath(currentPathSegments);
    if (updateHistory && browserPath !== window.location.pathname)
        window.history.pushState({}, "", browserPath);

    renderBreadcrumbs();
    loadFiles();
}

function setNewMenuOpen(isOpen) {
    newMenu.hidden = !isOpen;
    newButton.setAttribute("aria-expanded", String(isOpen));
}

newButton.addEventListener("click", () => {
    setNewMenuOpen(newMenu.hidden);
});

newFolderButton.addEventListener("click", () => {
    setNewMenuOpen(false);
    folderNameInput.value = "";
    folderErrorMessage.hidden = true;
    folderErrorMessage.textContent = "";
    createFolderDialog.showModal();
    folderNameInput.focus();
});

cancelFolderButton.addEventListener("click", () => {
    createFolderDialog.close();
});

createFolderForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    folderErrorMessage.hidden = true;
    createFolderSubmitButton.disabled = true;

    try {
        const response = await fetch("/api/files/create", {
            method: "POST",
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({
                name: folderNameInput.value,
                parentPath: currentPathSegments.map((segment) => segment.id)
            })
        });

        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok) {
            const message = await response.text();
            throw new Error(message || `Folder creation failed with status ${response.status}`);
        }

        createFolderDialog.close();
        loadFiles();
    }
    catch (error) {
        console.error("Unable to create folder:", error);
        folderErrorMessage.textContent = error instanceof Error ? error.message : "Unable to create folder";
        folderErrorMessage.hidden = false;
        folderNameInput.focus();
    }
    finally {
        createFolderSubmitButton.disabled = false;
    }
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
        fileBrowser.classList.toggle("shared-files-view", currentSection === "shared-with-you");

        if (currentSection === "all-files")
            navigateToPath([]);
        else if (currentSection === "shared-with-you") {
            renderBreadcrumbs();
            showFileListMessage("Content shared with you will be shown here");
        }
    });
});

window.addEventListener("popstate", () => {
    navigateToPath(getPathSegmentsFromLocation(), false);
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
    if (file.isDirectory) {
        row.tabIndex = 0;
        row.setAttribute("aria-label", `Open folder ${file.name}`);
        const folderPath = [...currentPathSegments, { name: file.name, id: file.id }];
        row.addEventListener("click", () => navigateToPath(folderPath));
        row.addEventListener("keydown", (event) => {
            if (event.key === "Enter" || event.key === " ") {
                event.preventDefault();
                navigateToPath(folderPath);
            }
        });
    }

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
    const requestedPathSegments = [...currentPathSegments];
    const requestedBrowserPath = getBrowserPath(requestedPathSegments);
    try {
        const apiPath = `/api/files${requestedPathSegments.map((segment) => `/${segment.id}`).join("")}`;
        const response = await fetch(apiPath);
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
                typeof file.modifiedAt !== "string" ||
                (file.isDirectory && (typeof file.id !== "string" || !/^[1-9]\d*$/.test(file.id)))
            ) {
                throw new Error("The file list response contained an invalid item");
            }
            return createFileRow(file);
        });

        if (currentSection !== "all-files" || getBrowserPath(currentPathSegments) !== requestedBrowserPath)
            return;

        fileListBody.replaceChildren();

        if (rows.length === 0) {
            showFileListMessage("There are no files here, create new folder or upload content");
            return;
        }

        fileListBody.append(...rows);
    }
    catch (error) {
        if (currentSection !== "all-files" || getBrowserPath(currentPathSegments) !== requestedBrowserPath)
            return;

        console.error("Unable to load user files:", error);
        showFileListMessage("Unable to load files, please try again later");
    }
}

loadCurrentUser();
loadFiles();
renderBreadcrumbs();