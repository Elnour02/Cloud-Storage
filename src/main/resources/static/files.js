import { getBrowserPath, getPathSegmentsFromLocation, renderBreadcrumbs } from "/static/files-navigation.js";
import { closeFileActionsMenu, loadFiles, showFileListMessage } from "/static/files-list.js";

const pageContent = document.querySelector(".page-content");
const panelToggle = document.querySelector(".panel-toggle");
const userAvatar = document.querySelector(".user-avatar");
const userMenu = document.querySelector(".user-menu");
const userMenuName = document.querySelector(".user-menu-name");
const newButton = document.querySelector(".new-button");
const newMenu = document.querySelector("#new-menu");
const newFolderButton = document.querySelector(".new-folder-option");
const uploadFilesButton = document.querySelector(".upload-files-option");
const uploadFolderButton = document.querySelector(".upload-folder-option");
const uploadFilesInput = document.querySelector(".upload-files-input");
const uploadFolderInput = document.querySelector(".upload-folder-input");
const uploadProgressDialog = document.querySelector(".upload-progress-dialog");
const uploadProgress = document.querySelector(".upload-progress");
const uploadProgressValue = document.querySelector(".upload-progress-value");
const uploadError = document.querySelector(".upload-error");
const uploadDoneButton = document.querySelector(".upload-done-button");
const createFolderDialog = document.querySelector(".create-folder-dialog");
const createFolderForm = document.querySelector(".create-folder-form");
const createFolderTitle = document.querySelector("#create-folder-title");
const folderNameLabel = document.querySelector(".folder-name-label");
const folderNameInput = document.querySelector(".folder-name-input");
const folderErrorMessage = document.querySelector(".folder-error-message");
const cancelFolderButton = document.querySelector(".dialog-cancel-button");
const createFolderSubmitButton = document.querySelector(".dialog-create-button");
const modeButtons = document.querySelectorAll(".side-panel-button");
const breadcrumbs = document.querySelector(".breadcrumbs");
const fileBrowser = document.querySelector(".file-browser");
const fileListBody = document.querySelector(".file-list-body");
const viewToggleButton = document.querySelector(".view-toggle");
const gridViewIcon = document.querySelector(".grid-view-icon");
const listViewIcon = document.querySelector(".list-view-icon");
const fileSortButtons = document.querySelectorAll(".file-sort-button");
const narrowViewport = window.matchMedia("(max-width: 800px), (max-width: 1000px) and (max-height: 500px) and (orientation: landscape)");
const portraitPhone = window.matchMedia("(max-width: 640px) and (orientation: portrait)");

if (
    !(pageContent instanceof HTMLElement) ||
    !(panelToggle instanceof HTMLButtonElement) ||
    !(userAvatar instanceof HTMLButtonElement) ||
    !(userMenu instanceof HTMLElement) ||
    !(userMenuName instanceof HTMLElement) ||
    !(newButton instanceof HTMLButtonElement) ||
    !(newMenu instanceof HTMLElement) ||
    !(newFolderButton instanceof HTMLButtonElement) ||
    !(uploadFilesButton instanceof HTMLButtonElement) ||
    !(uploadFolderButton instanceof HTMLButtonElement) ||
    !(uploadFilesInput instanceof HTMLInputElement) ||
    !(uploadFolderInput instanceof HTMLInputElement) ||
    !(uploadProgressDialog instanceof HTMLDialogElement) ||
    !(uploadProgress instanceof HTMLProgressElement) ||
    !(uploadProgressValue instanceof HTMLOutputElement) ||
    !(uploadError instanceof HTMLParagraphElement) ||
    !(uploadDoneButton instanceof HTMLButtonElement) ||
    !(createFolderDialog instanceof HTMLDialogElement) ||
    !(createFolderForm instanceof HTMLFormElement) ||
    !(createFolderTitle instanceof HTMLHeadingElement) ||
    !(folderNameLabel instanceof HTMLLabelElement) ||
    !(folderNameInput instanceof HTMLInputElement) ||
    !(folderErrorMessage instanceof HTMLParagraphElement) ||
    !(cancelFolderButton instanceof HTMLButtonElement) ||
    !(createFolderSubmitButton instanceof HTMLButtonElement) ||
    modeButtons.length !== 2 ||
    !(breadcrumbs instanceof HTMLOListElement) ||
    !(fileBrowser instanceof HTMLElement) ||
    !(fileListBody instanceof HTMLElement) ||
    !(viewToggleButton instanceof HTMLButtonElement) ||
    !(gridViewIcon instanceof SVGSVGElement) ||
    !(listViewIcon instanceof SVGSVGElement) ||
    fileSortButtons.length !== 3
) {
    throw new Error("The left-panel toggle could not be initialized");
}

const viewModeStorageKey = "fileBrowserViewMode";
const sortStorageKey = "fileBrowserSort";
let currentSection = "all-files";
let currentPathSegments = getPathSegmentsFromLocation();
let renamingFile = null;
let currentUsername = null;
let fileSort = getStoredFileSort();
let parentNavigationPending = false;

function getStoredFileSort() {
    try {
        const storedSort = JSON.parse(window.localStorage.getItem(sortStorageKey));
        if (
            storedSort &&
            ["name", "modified", "size"].includes(storedSort.column) &&
            ["asc", "desc"].includes(storedSort.direction)
        )
            return storedSort;
    }
    catch (error) {
        console.error("Unable to read the file sort preference:", error);
    }
    return { column: "name", direction: "asc" };
}

function saveFileSort() {
    try {
        window.localStorage.setItem(sortStorageKey, JSON.stringify(fileSort));
    }
    catch (error) {
        console.error("Unable to save the file sort preference:", error);
    }
}

function updateFileSortButtons() {
    fileSortButtons.forEach((button) => {
        if (!(button instanceof HTMLButtonElement))
            return;
        const isEnabled = button.dataset.sortColumn === fileSort.column;
        button.setAttribute("aria-sort", isEnabled ? (fileSort.direction === "asc" ? "ascending" : "descending") : "none");
        const arrow = button.querySelector(".file-sort-arrow");
        if (arrow)
            arrow.classList.toggle("is-descending", isEnabled && fileSort.direction === "desc");
            arrow.classList.toggle("is-active", isEnabled);
    });
}

fileSortButtons.forEach((button) => {
    button.addEventListener("click", () => {
        const column = button.dataset.sortColumn;
        if (!["name", "modified", "size"].includes(column))
            return;
        fileSort = {
            column,
            direction: fileSort.column === column && fileSort.direction === "asc" ? "desc" : "asc"
        };
        saveFileSort();
        updateFileSortButtons();
        loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath, openRenameDialog, () => fileSort);
    });
});

function getStoredGridViewEnabled() {
    try {
        const storedViewMode = window.localStorage.getItem(viewModeStorageKey);
        return storedViewMode === "grid";
    }
    catch (error) {
        console.error("Unable to read the file view preference:", error);
        return false;
    }
}

function setUserMenuOpen(isOpen) {
    userMenu.hidden = !isOpen;
    userAvatar.setAttribute("aria-expanded", String(isOpen));

    if (!isOpen) {
        userMenu.style.removeProperty("--user-menu-top");
        userMenu.style.removeProperty("--user-menu-left");
        userMenu.style.removeProperty("--user-menu-max-height");
        userMenu.style.removeProperty("--user-menu-max-width");
        return;
    }

    const viewport = window.visualViewport;
    const viewportLeft = viewport?.offsetLeft ?? 0;
    const viewportTop = viewport?.offsetTop ?? 0;
    const viewportWidth = viewport?.width ?? window.innerWidth;
    const viewportHeight = viewport?.height ?? window.innerHeight;
    const margin = 8;
    const gap = 8;
    const avatarBounds = userAvatar.getBoundingClientRect();
    userMenu.style.setProperty("--user-menu-max-width", `${Math.max(0, viewportWidth - margin * 2)}px`);
    userMenu.style.setProperty("--user-menu-max-height", `${Math.max(0, viewportHeight - margin * 2)}px`);
    userMenu.style.setProperty("--user-menu-top", `${viewportTop + margin}px`);
    userMenu.style.setProperty("--user-menu-left", `${viewportLeft + margin}px`);

    const menuBounds = userMenu.getBoundingClientRect();
    const availableBelow = viewportTop + viewportHeight - margin - avatarBounds.bottom - gap;
    const availableAbove = avatarBounds.top - gap - viewportTop - margin;
    const opensAbove = menuBounds.height > availableBelow && availableAbove > availableBelow;
    const maxTop = viewportTop + viewportHeight - margin - menuBounds.height;
    const top = Math.min(
        Math.max(opensAbove ? avatarBounds.top - menuBounds.height - gap : avatarBounds.bottom + gap, viewportTop + margin),
        maxTop
    );
    const maxLeft = viewportLeft + viewportWidth - margin - menuBounds.width;
    const left = Math.min(Math.max(avatarBounds.right - menuBounds.width, viewportLeft + margin), maxLeft);
    userMenu.style.setProperty("--user-menu-top", `${top}px`);
    userMenu.style.setProperty("--user-menu-left", `${left}px`);
}

function setGridViewEnabled(isEnabled) {
    fileBrowser.classList.toggle("grid-view", isEnabled);
    gridViewIcon.toggleAttribute("hidden", isEnabled);
    listViewIcon.toggleAttribute("hidden", !isEnabled);
    const label = isEnabled ? "Switch to list view" : "Switch to grid view";
    viewToggleButton.setAttribute("aria-label", label);
    viewToggleButton.title = label;

    try {
        window.localStorage.setItem(viewModeStorageKey, isEnabled ? "grid" : "list");
    }
    catch (error) {
        console.error("Unable to save the file view preference:", error);
    }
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

    renderBreadcrumbs(breadcrumbs, currentSection, currentPathSegments, navigateToPath);
    loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath, openRenameDialog, () => fileSort);
}

function getFileNameWithoutExtension(name) {
    const extensionSeparator = name.lastIndexOf(".");
    return extensionSeparator > 0 && extensionSeparator < name.length - 1
        ? name.slice(0, extensionSeparator)
        : name;
}

function openRenameDialog(file) {
    renamingFile = file;
    createFolderTitle.textContent = `Rename ${file.isDirectory ? "folder" : "file"}`;
    folderNameLabel.textContent = "New name";
    folderNameInput.value = file.isDirectory ? file.name : getFileNameWithoutExtension(file.name);
    folderNameInput.placeholder = "Enter a new name";
    createFolderSubmitButton.textContent = "Rename";
    clearFolderError();
    createFolderDialog.showModal();
    folderNameInput.focus();
    folderNameInput.select();
}

function resetFolderDialog() {
    renamingFile = null;
    createFolderTitle.textContent = "Create new folder";
    folderNameLabel.textContent = "Folder name";
    folderNameInput.placeholder = "Enter folder name";
    createFolderSubmitButton.textContent = "Create";
}

function setNewMenuOpen(isOpen) {
    newMenu.hidden = !isOpen;
    newButton.setAttribute("aria-expanded", String(isOpen));
}

function clearFolderError() {
    folderErrorMessage.hidden = true;
    folderErrorMessage.textContent = "";
    folderNameInput.removeAttribute("aria-invalid");
}

newButton.addEventListener("click", () => {
    setNewMenuOpen(newMenu.hidden);
});

newFolderButton.addEventListener("click", () => {
    setNewMenuOpen(false);
    resetFolderDialog();
    folderNameInput.value = "";
    clearFolderError();
    createFolderDialog.showModal();
    folderNameInput.focus();
});

function openUploadPicker(input) {
    setNewMenuOpen(false);
    input.value = "";
    input.click();
}

uploadFilesButton.addEventListener("click", () => {
    openUploadPicker(uploadFilesInput);
});

uploadFolderButton.addEventListener("click", () => {
    openUploadPicker(uploadFolderInput);
});

let isUploading = false;

function showUploadDialog(input) {
    const files = Array.from(input.files ?? []);
    if (files.length === 0)
        return;
    isUploading = false;
    isUploading = false;
    uploadProgress.max = files.length;
    uploadProgress.value = 0;
    uploadProgress.hidden = false;
    uploadProgressValue.value = `0 of ${files.length} files uploaded`;
    uploadProgressValue.hidden = false;
    uploadError.textContent = "";
    uploadError.hidden = true;
    uploadDoneButton.hidden = true;
    uploadProgressDialog.showModal();
    startUpload(input, files);
}

uploadFilesInput.addEventListener("change", () => {
    showUploadDialog(uploadFilesInput);
});

uploadFolderInput.addEventListener("change", () => {
    showUploadDialog(uploadFolderInput);
});

class UploadRequestError extends Error {
    constructor(message, status) {
        super(message);
        this.status = status;
    }
}

class UploadNetworkError extends Error {}

function uploadFile(file, relativePath, destinationFolderId) {
    return new Promise((resolve, reject) => {
        const request = new XMLHttpRequest();
        const endpoint = destinationFolderId ? `/api/files/${encodeURIComponent(destinationFolderId)}/upload` : "/api/files/upload";
        request.open("POST", endpoint);
        request.setRequestHeader("X-Upload-Path", encodeURIComponent(relativePath));
        if (Number.isFinite(file.lastModified) && file.lastModified > 0)
            request.setRequestHeader("X-Upload-Modified", String(Math.trunc(file.lastModified)));
        request.addEventListener("load", () => {
            if (request.status >= 200 && request.status < 300)
                resolve();
            else
                reject(new UploadRequestError(request.responseText || `Upload failed with status ${request.status}`, request.status));
        });
        request.addEventListener("error", () => reject(new UploadNetworkError("Network error while uploading file")));
        request.addEventListener("abort", () => reject(new Error("Upload was interrupted")));
        request.send(file);
    });
}

async function startUpload(input, files) {
    if (isUploading)
        return;

    const destinationFolderId = currentPathSegments.at(-1)?.id ?? "";
    let uploadedCount = 0;

    isUploading = true;

    try {
        for (const file of files) {
            await uploadFile(file, file.webkitRelativePath || file.name, destinationFolderId);
            uploadedCount += 1;
            uploadProgress.value = uploadedCount;
            uploadProgressValue.value = `${uploadedCount} of ${files.length} ${files.length === 1 ? "file" : "files"} uploaded`;
        }
    }
    catch (error) {
        if (error instanceof UploadRequestError && error.status === 401) {
            window.location.href = "/";
        }
        else {
            console.error("Unable to upload files:", error);
            uploadError.textContent = error instanceof UploadNetworkError ? error.message : "Something went wrong";
            uploadError.hidden = false;
        }
    }
    finally {
        isUploading = false;
        input.value = "";
        uploadDoneButton.hidden = false;
        if (uploadedCount > 0)
            loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath, openRenameDialog, () => fileSort);
    }
}

uploadDoneButton.addEventListener("click", () => {
    uploadProgressDialog.close();
});

uploadProgressDialog.addEventListener("cancel", (event) => {
    if (isUploading)
        event.preventDefault();
});

folderNameInput.addEventListener("beforeinput", (event) => {
    if (
        renamingFile &&
        !renamingFile.isDirectory &&
        event instanceof InputEvent &&
        event.data?.includes(".")
    )
        event.preventDefault();
});

folderNameInput.addEventListener("input", () => {
    if (renamingFile && !renamingFile.isDirectory && folderNameInput.value.includes(".")) {
        const value = folderNameInput.value;
        const selectionStart = folderNameInput.selectionStart;
        folderNameInput.value = value.replaceAll(".", "");
        if (selectionStart !== null) {
            const nextPosition = value.slice(0, selectionStart).replaceAll(".", "").length;
            folderNameInput.setSelectionRange(nextPosition, nextPosition);
        }
    }

    if (!folderErrorMessage.hidden)
        clearFolderError();
});

cancelFolderButton.addEventListener("click", () => {
    createFolderDialog.close();
});

createFolderForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    clearFolderError();
    createFolderSubmitButton.disabled = true;

    try {
        const parentFolderId = currentPathSegments.at(-1)?.id;
        const endpoint = renamingFile
            ? `/api/files/${encodeURIComponent(renamingFile.id)}/rename`
            : parentFolderId
                ? `/api/files/${encodeURIComponent(parentFolderId)}/create`
                : "/api/files/create";
        const response = await fetch(endpoint, {
            method: "POST",
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({
                name: folderNameInput.value
            })
        });

        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok) {
            const message = await response.text();
            if (response.status === 400 || response.status === 409) {
                folderErrorMessage.textContent = message;
                folderErrorMessage.hidden = false;
                folderNameInput.setAttribute("aria-invalid", "true");
                folderNameInput.focus();
                return;
            }
            throw new Error(message || `Folder creation failed with status ${response.status}`);
        }

        createFolderDialog.close();
        renamingFile = null;
        loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath, openRenameDialog, () => fileSort);
    }
    catch (error) {
        console.error(renamingFile ? "Unable to rename file or folder:" : "Unable to create folder:", error);
        folderErrorMessage.textContent = error instanceof TypeError
            ? "Network error while saving name"
            : error instanceof Error
                ? "Something went wrong"
                : "Unable to save name";
        folderErrorMessage.hidden = false;
        folderNameInput.setAttribute("aria-invalid", "true");
        folderNameInput.focus();
    }
    finally {
        createFolderSubmitButton.disabled = false;
    }
});

document.addEventListener("click", (event) => {
    if (event.target instanceof Node && !newButton.parentElement?.contains(event.target))
        setNewMenuOpen(false);

    if (event.target instanceof Node && !userAvatar.parentElement?.contains(event.target))
        setUserMenuOpen(false);

    const clickedActionCell = event.target instanceof Element ? event.target.closest(".file-row-action-cell") : null;
    fileListBody.querySelectorAll(".file-row-actions-menu:not([hidden])").forEach((menu) => {
        if (menu.parentElement !== clickedActionCell)
            closeFileActionsMenu(menu);
    });
});

document.addEventListener("scroll", (event) => {
    if (event.target instanceof Element && event.target.closest(".file-row-actions-menu"))
        return;

    fileListBody.querySelectorAll(".file-row-actions-menu:not([hidden])").forEach(closeFileActionsMenu);
}, true);

document.addEventListener("keydown", (event) => {
    if (event.key === "Escape" && !userMenu.hidden) {
        setUserMenuOpen(false);
        userAvatar.focus();
        return;
    }

    const openFileActionsMenu = fileListBody.querySelector(".file-row-actions-menu:not([hidden])");
    if (event.key === "Escape" && openFileActionsMenu instanceof HTMLElement) {
        closeFileActionsMenu(openFileActionsMenu);
        const actionsButton = openFileActionsMenu.previousElementSibling;
        if (actionsButton instanceof HTMLButtonElement)
            actionsButton.focus();
        return;
    }

    if (event.key === "Escape" && !newMenu.hidden) {
        setNewMenuOpen(false);
        newButton.focus();
        return;
    }

    if (event.key === "Backspace" && !event.repeat && !event.altKey && !event.ctrlKey && !event.metaKey && !event.shiftKey) {
        // Leave Backspace alone while typing or while a dialog is open
        const target = event.target;
        if (target instanceof HTMLElement && (target.isContentEditable || target.closest("input, textarea, select")))
            return;
        if (document.querySelector("dialog[open]"))
            return;

        event.preventDefault();
        goToParentFolder();
    }
});

async function goToParentFolder() {
    if (currentSection !== "all-files" || currentPathSegments.length === 0 || parentNavigationPending)
        return;

    const folderId = currentPathSegments.at(-1).id;
    parentNavigationPending = true;
    try {
        const response = await fetch(`/api/files/${encodeURIComponent(folderId)}/parent`);
        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok)
            throw new Error(`Parent folder request failed with status ${response.status}`);

        const parentPath = await response.json();
        if (!Array.isArray(parentPath))
            throw new Error("The parent folder response is not a path");

        // Ignore the result if the user navigated elsewhere while the request was in flight
        if (currentSection === "all-files" && currentPathSegments.at(-1)?.id === folderId)
            navigateToPath(parentPath.map((segment) => ({ name: String(segment.name), id: String(segment.id) })));
    }
    catch (error) {
        console.error("Unable to go to the parent folder:", error);
    }
    finally {
        parentNavigationPending = false;
    }
}

const setPanelHidden = (isHidden) => {
    const isPortraitPanelOpen = !isHidden && portraitPhone.matches;
    pageContent.classList.toggle("panel-hidden", isHidden);
    pageContent.classList.toggle("panel-open", isPortraitPanelOpen);
    document.documentElement.classList.toggle("panel-open", isPortraitPanelOpen);
    panelToggle.setAttribute("aria-expanded", String(!isHidden));
    panelToggle.setAttribute("aria-label", isHidden ? "Show left panel" : "Hide left panel");
};

setPanelHidden(narrowViewport.matches);

panelToggle.addEventListener("click", () => {
    setPanelHidden(!pageContent.classList.contains("panel-hidden"));
});

userAvatar.addEventListener("click", () => {
    setUserMenuOpen(userMenu.hidden);
});

viewToggleButton.addEventListener("click", () => {
    setGridViewEnabled(!fileBrowser.classList.contains("grid-view"));
});

narrowViewport.addEventListener("change", (event) => {
    setPanelHidden(event.matches);
});

portraitPhone.addEventListener("change", () => {
    setPanelHidden(pageContent.classList.contains("panel-hidden"));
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
            renderBreadcrumbs(breadcrumbs, currentSection, currentPathSegments, navigateToPath);
            showFileListMessage(fileListBody, "Content shared with you will be shown here");
        }

        if (portraitPhone.matches) {
            setPanelHidden(true);
            panelToggle.focus();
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

        currentUsername = user.username;
        userMenuName.textContent = currentUsername;
        const initial = Array.from(currentUsername)[0].toLocaleUpperCase();
        userAvatar.textContent = initial;
        userAvatar.setAttribute("aria-label", `Current user: ${currentUsername}`);
        userAvatar.title = currentUsername;
    }
    catch (error) {
        console.error("Unable to load current user:", error);
    }
}

loadCurrentUser();
setGridViewEnabled(getStoredGridViewEnabled());
updateFileSortButtons();
loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath, openRenameDialog, () => fileSort);
renderBreadcrumbs(breadcrumbs, currentSection, currentPathSegments, navigateToPath);