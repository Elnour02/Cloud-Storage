import { getBrowserPath, getPathSegmentsFromLocation, getSectionFromLocation, renderBreadcrumbs, sectionPaths } from "/static/files-navigation.js";
import { closeFileActionsMenu, loadFiles, loadTrash, showFileListMessage } from "/static/files-list.js";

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
const nameDialog = document.querySelector(".name-dialog");
const nameDialogForm = document.querySelector(".name-dialog-form");
const nameDialogTitle = document.querySelector("#name-dialog-title");
const folderNameLabel = document.querySelector(".folder-name-label");
const folderNameInput = document.querySelector(".folder-name-input");
const folderErrorMessage = document.querySelector(".folder-error-message");
const cancelFolderButton = document.querySelector(".dialog-cancel-button");
const nameDialogSubmitButton = document.querySelector(".name-dialog-submit");
const modeButtons = document.querySelectorAll(".side-panel-button");
const breadcrumbs = document.querySelector(".breadcrumbs");
const breadcrumbBar = document.querySelector(".breadcrumb-bar");
const fileBrowser = document.querySelector(".file-browser");
const fileListBody = document.querySelector(".file-list-body");
const viewToggleButton = document.querySelector(".view-toggle");
const gridViewIcon = document.querySelector(".grid-view-icon");
const listViewIcon = document.querySelector(".list-view-icon");
const fileSortButtons = document.querySelectorAll(".file-sort-button");
const modifiedSortLabel = document.querySelector('.file-sort-button[data-sort-column="modified"] span');
const emptyTrashButton = document.querySelector(".empty-trash-button");
const confirmDialog = document.querySelector(".confirm-dialog");
const confirmDialogTitle = document.querySelector("#confirm-dialog-title");
const confirmDialogMessage = document.querySelector(".confirm-dialog-message");
const confirmDialogCancel = document.querySelector(".confirm-dialog-cancel");
const confirmDialogConfirm = document.querySelector(".confirm-dialog-confirm");
// Must match the breakpoints in files.css: on narrow screens the side panel starts hidden, and on a portrait
// phone it opens over the file list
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
    !(nameDialog instanceof HTMLDialogElement) ||
    !(nameDialogForm instanceof HTMLFormElement) ||
    !(nameDialogTitle instanceof HTMLHeadingElement) ||
    !(folderNameLabel instanceof HTMLLabelElement) ||
    !(folderNameInput instanceof HTMLInputElement) ||
    !(folderErrorMessage instanceof HTMLParagraphElement) ||
    !(cancelFolderButton instanceof HTMLButtonElement) ||
    !(nameDialogSubmitButton instanceof HTMLButtonElement) ||
    modeButtons.length !== 3 ||
    !(breadcrumbs instanceof HTMLOListElement) ||
    !(breadcrumbBar instanceof HTMLElement) ||
    !(fileBrowser instanceof HTMLElement) ||
    !(fileListBody instanceof HTMLElement) ||
    !(viewToggleButton instanceof HTMLButtonElement) ||
    !(gridViewIcon instanceof SVGSVGElement) ||
    !(listViewIcon instanceof SVGSVGElement) ||
    fileSortButtons.length !== 3 ||
    !(modifiedSortLabel instanceof HTMLSpanElement) ||
    !(emptyTrashButton instanceof HTMLButtonElement) ||
    !(confirmDialog instanceof HTMLDialogElement) ||
    !(confirmDialogTitle instanceof HTMLHeadingElement) ||
    !(confirmDialogMessage instanceof HTMLParagraphElement) ||
    !(confirmDialogCancel instanceof HTMLButtonElement) ||
    !(confirmDialogConfirm instanceof HTMLButtonElement)
) {
    throw new Error("The left-panel toggle could not be initialized");
}

const viewModeStorageKey = "fileBrowserViewMode";
const sortStorageKey = "fileBrowserSort";
let currentSection = getSectionFromLocation();
let currentPathSegments = currentSection === "all-files" ? getPathSegmentsFromLocation() : [];
let renamingFile = null;
let currentUsername = null;
let fileSort = getStoredFileSort();
let parentNavigationPending = false;

// Shows the dialog and resolves to true when the user picks the confirm button. With showCancel false it is
// a plain notice with a single button. The confirm button has focus, so Enter confirms; Tab then Enter, or
// Escape, cancels
function openConfirmDialog({ title, message, confirmLabel, showCancel = true, destructive = true }) {
    return new Promise((resolve) => {
        if (confirmDialog.open)
            confirmDialog.close("cancel");
        confirmDialogTitle.textContent = title;
        confirmDialogMessage.textContent = message;
        confirmDialogConfirm.textContent = confirmLabel;
        confirmDialogConfirm.classList.toggle("dialog-danger-button", destructive);
        confirmDialogCancel.hidden = !showCancel;
        confirmDialog.returnValue = "";
        confirmDialog.addEventListener("close", () => resolve(confirmDialog.returnValue === "confirm"), { once: true });
        confirmDialog.showModal();
        confirmDialogConfirm.focus();
    });
}

// Holding Enter on the menu option that opened the dialog must not go on to confirm it: auto-repeated
// presses would otherwise reach the confirm button as soon as it has focus
confirmDialog.addEventListener("keydown", (event) => {
    if (event.key === "Enter" && event.repeat)
        event.preventDefault();
});

function showError(message) {
    openConfirmDialog({ title: "Something went wrong", message, confirmLabel: "OK", showCancel: false, destructive: false });
}

const listHandlers = {
    onItemsChanged: () => reloadFiles(),
    showError,
    confirm: (options) => openConfirmDialog(options),
    onTrashLoaded: (itemCount) => {
        emptyTrashButton.disabled = itemCount === 0;
    }
};

// Reloads whatever the current section shows
function reloadFiles() {
    if (currentSection === "trash")
        loadTrash(fileListBody, () => currentSection, () => fileSort, listHandlers);
    else if (currentSection === "all-files")
        loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath, openRenameDialog, () => fileSort, listHandlers);
}

// The trash replaces "+ New" with "Empty trash", hides the breadcrumb bar, and shows the deletion date in
// the date column
function updateSectionControls() {
    const inTrash = currentSection === "trash";
    if (inTrash)
        setNewMenuOpen(false);
    newButton.hidden = inTrash;
    emptyTrashButton.hidden = !inTrash;
    breadcrumbBar.hidden = inTrash;
    modifiedSortLabel.textContent = inTrash ? "Date deleted" : "Last modified";
    fileBrowser.classList.toggle("shared-files-view", currentSection === "shared-with-you");
    fileBrowser.classList.toggle("trash-view", inTrash);
}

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
        if (arrow) {
            arrow.classList.toggle("is-descending", isEnabled && fileSort.direction === "desc");
            arrow.classList.toggle("is-active", isEnabled);
        }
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
        reloadFiles();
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

// Positioned like the file actions menu (see createActionsCell in files-list.js): measured against the visual
// viewport and kept on screen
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

function setActiveSectionButton(section) {
    modeButtons.forEach((button) => {
        const isActive = button.dataset.section === section;
        button.classList.toggle("is-active", isActive);
        button.setAttribute("aria-pressed", String(isActive));
    });
}

// Shows the trash or "Shared with you", each at its own URL so it survives a refresh and can be linked to
function showSection(section, updateHistory = true) {
    currentSection = section;
    currentPathSegments = [];
    setActiveSectionButton(section);
    updateSectionControls();

    if (updateHistory && sectionPaths[section] !== window.location.pathname)
        window.history.pushState({}, "", sectionPaths[section]);

    if (section === "shared-with-you") {
        renderBreadcrumbs(breadcrumbs, currentSection, currentPathSegments, navigateToPath);
        showFileListMessage(fileListBody, "Content shared with you will be shown here");
    }
    else if (section === "trash") {
        emptyTrashButton.disabled = true;
        reloadFiles();
    }
}

// Shows the page that matches the address bar, on first load and on Back/Forward
function showLocation() {
    const section = getSectionFromLocation();
    if (section === "all-files")
        navigateToPath(getPathSegmentsFromLocation(), false);
    else
        showSection(section, false);
}

function navigateToPath(segments, updateHistory = true) {
    currentSection = "all-files";
    currentPathSegments = segments;
    setActiveSectionButton("all-files");
    updateSectionControls();

    const browserPath = getBrowserPath(currentPathSegments);
    if (updateHistory && browserPath !== window.location.pathname)
        window.history.pushState({}, "", browserPath);

    renderBreadcrumbs(breadcrumbs, currentSection, currentPathSegments, navigateToPath);
    reloadFiles();
}

// The extension starts at the last dot, but a leading dot (.env) or a trailing one does not start one. The
// server uses the same rule
function getFileExtension(name) {
    const extensionSeparator = name.lastIndexOf(".");
    return extensionSeparator > 0 && extensionSeparator < name.length - 1 ? name.slice(extensionSeparator) : "";
}

function getFileNameWithoutExtension(name) {
    return name.slice(0, name.length - getFileExtension(name).length);
}

function openRenameDialog(file) {
    renamingFile = file;
    nameDialogTitle.textContent = `Rename ${file.isDirectory ? "folder" : "file"}`;
    // A file keeps its extension whatever is typed, so the label says which one
    const extension = file.isDirectory ? "" : getFileExtension(file.name);
    folderNameLabel.textContent = extension ? `New name (keeps ${extension})` : "New name";
    folderNameInput.value = file.isDirectory ? file.name : getFileNameWithoutExtension(file.name);
    folderNameInput.placeholder = "Enter a new name";
    nameDialogSubmitButton.textContent = "Rename";
    clearFolderError();
    nameDialog.showModal();
    folderNameInput.focus();
    folderNameInput.select();
}

function resetNameDialog() {
    renamingFile = null;
    nameDialogTitle.textContent = "Create new folder";
    folderNameLabel.textContent = "Folder name";
    folderNameInput.placeholder = "Enter folder name";
    nameDialogSubmitButton.textContent = "Create";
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
    resetNameDialog();
    folderNameInput.value = "";
    clearFolderError();
    nameDialog.showModal();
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

// The body is the raw file; its path (including folders, for a folder upload) and its own modified time are
// sent in headers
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
        // One file at a time: the first failure stops the rest, and the files of a folder upload never compete
        // to create the same subfolders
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
            reloadFiles();
    }
}

emptyTrashButton.addEventListener("click", async () => {
    const confirmed = await openConfirmDialog({
        title: "Empty trash?",
        message: "Everything in the trash will be deleted permanently. This cannot be undone.",
        confirmLabel: "Empty trash"
    });
    if (!confirmed)
        return;

    emptyTrashButton.disabled = true;
    try {
        const response = await fetch("/api/trash", { method: "DELETE" });
        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok)
            throw new Error((await response.text()) || `Empty trash failed with status ${response.status}`);
    }
    catch (error) {
        console.error("Unable to empty trash:", error);
        showError("Unable to empty the trash");
    }
    reloadFiles();
});

uploadDoneButton.addEventListener("click", () => {
    uploadProgressDialog.close();
});

uploadProgressDialog.addEventListener("cancel", (event) => {
    if (isUploading)
        event.preventDefault();
});

folderNameInput.addEventListener("input", () => {
    if (!folderErrorMessage.hidden)
        clearFolderError();
});

cancelFolderButton.addEventListener("click", () => {
    nameDialog.close();
});

nameDialogForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    clearFolderError();

    // The server refuses this too; checking here gives a clearer message than its generic one
    if (
        renamingFile &&
        !renamingFile.isDirectory &&
        !getFileExtension(renamingFile.name) &&
        getFileExtension(folderNameInput.value.trim())
    ) {
        folderErrorMessage.textContent = "A file without an extension cannot get one by renaming";
        folderErrorMessage.hidden = false;
        folderNameInput.setAttribute("aria-invalid", "true");
        folderNameInput.focus();
        return;
    }

    nameDialogSubmitButton.disabled = true;

    try {
        const parentFolderId = currentPathSegments.at(-1)?.id;
        const endpoint = renamingFile
            ? `/api/files/${encodeURIComponent(renamingFile.id)}`
            : parentFolderId
                ? `/api/files/${encodeURIComponent(parentFolderId)}/create`
                : "/api/files/create";
        const response = await fetch(endpoint, {
            method: renamingFile ? "PATCH" : "POST",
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

        nameDialog.close();
        renamingFile = null;
        reloadFiles();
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
        nameDialogSubmitButton.disabled = false;
    }
});

// A click anywhere outside an open menu closes it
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

// The file actions menus are positioned once when opened, so they would drift away from their row on scroll.
// Listening in the capture phase catches scrolling of any element, not only the page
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

// On a portrait phone the open panel covers the page, and the panel-open class on <html> stops the page behind
// it from scrolling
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
        const section = button.dataset.section;
        if (section !== "all-files" && !(section in sectionPaths))
            throw new Error("The selected section has no valid identifier");

        if (section === "all-files")
            navigateToPath([]);
        else
            showSection(section);

        if (portraitPhone.matches) {
            setPanelHidden(true);
            panelToggle.focus();
        }
    });
});

window.addEventListener("popstate", showLocation);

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
showLocation();