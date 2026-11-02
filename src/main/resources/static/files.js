import { getBrowserPath, getPathSegmentsFromLocation, renderBreadcrumbs } from "/static/files-navigation.js";
import { loadFiles, showFileListMessage } from "/static/files-list.js";

const pageContent = document.querySelector(".page-content");
const panelToggle = document.querySelector(".panel-toggle");
const userAvatar = document.querySelector(".user-avatar");
const newButton = document.querySelector(".new-button");
const newMenu = document.querySelector(".new-menu");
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
    loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath);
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

async function createUploadBatch() {
    const response = await fetch("/api/files/upload-batch", {
        method: "POST",
        headers: {
            "Content-Type": "application/json"
        },
        body: "{}"
    });
    if (!response.ok)
        throw new UploadRequestError(await response.text() || `Unable to start upload (status ${response.status})`, response.status);

    const batchId = (await response.text()).trim();
    if (!batchId)
        throw new Error("The server returned an empty upload batch ID");
    return batchId;
}

async function finalizeUploadBatch(batchId) {
    const response = await fetch("/api/files/upload-batch/finalize", {
        method: "POST",
        headers: {
            "Content-Type": "application/json"
        },
        body: JSON.stringify({ batchId })
    });
    if (!response.ok)
        throw new UploadRequestError(await response.text() || `Unable to finalize upload (status ${response.status})`, response.status);
}

function uploadFile(file, relativePath, destinationFolderId, batchId) {
    return new Promise((resolve, reject) => {
        const request = new XMLHttpRequest();
        request.open("POST", "/api/files/upload");
        request.setRequestHeader("X-Upload-Path", encodeURIComponent(relativePath));
        request.setRequestHeader("X-Upload-Parent-Id", destinationFolderId);
        request.setRequestHeader("X-Upload-Batch-Id", batchId);
        request.addEventListener("load", () => {
            if (request.status >= 200 && request.status < 300)
                resolve();
            else
                reject(new UploadRequestError(request.responseText || `Upload failed with status ${request.status}`, request.status));
        });
        request.addEventListener("error", () => reject(new Error("Network error while uploading file")));
        request.addEventListener("abort", () => reject(new Error("Upload was interrupted")));
        request.send(file);
    });
}

async function startUpload(input, files) {
    if (isUploading)
        return;

    const destinationFolderId = currentPathSegments.at(-1)?.id ?? "";
    let uploadedCount = 0;
    let batchId = null;

    isUploading = true;

    try {
        batchId = await createUploadBatch();
        for (const file of files) {
            await uploadFile(file, file.webkitRelativePath || file.name, destinationFolderId, batchId);
            uploadedCount += 1;
            uploadProgress.value = uploadedCount;
            uploadProgressValue.value =
                `${uploadedCount} of ${files.length} ${files.length === 1 ? "file" : "files"} uploaded`;
        }
    }
    catch (error) {
        if (error instanceof UploadRequestError && error.status === 401) {
            window.location.href = "/";
        }
        else {
            console.error("Unable to upload files:", error);
            uploadError.textContent = error instanceof Error ? error.message : "Unable to upload files";
            uploadError.hidden = false;
        }
    }
    finally {
        if (batchId) {
            try {
                await finalizeUploadBatch(batchId);
            }
            catch (error) {
                if (error instanceof UploadRequestError && error.status === 401) {
                    window.location.href = "/";
                }
                else {
                    console.error("Unable to finalize upload batch:", error);
                    const message = error instanceof Error ? error.message : "Unable to finalize upload";
                    uploadError.textContent = uploadError.hidden ? message : `${uploadError.textContent}. ${message}`;
                    uploadError.hidden = false;
                }
            }
        }

        isUploading = false;
        input.value = "";
        uploadDoneButton.hidden = false;
        if (uploadedCount > 0)
            loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath);
    }
}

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
    createFolderDialog.close();
});

createFolderForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    clearFolderError();
    createFolderSubmitButton.disabled = true;

    try {
        const response = await fetch("/api/files/create", {
            method: "POST",
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({
                name: folderNameInput.value,
                parentId: currentPathSegments.at(-1)?.id ?? null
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
        loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath);
    }
    catch (error) {
        console.error("Unable to create folder:", error);
        folderErrorMessage.textContent = error instanceof Error ? error.message : "Unable to create folder";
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

    const clickedActionCell = event.target instanceof Element ? event.target.closest(".file-row-action-cell") : null;
    fileListBody.querySelectorAll(".file-row-actions-menu:not([hidden])").forEach((menu) => {
        if (menu.parentElement !== clickedActionCell) {
            menu.hidden = true;
            menu.previousElementSibling?.setAttribute("aria-expanded", "false");
        }
    });
});

document.addEventListener("keydown", (event) => {
    const openFileActionsMenu = fileListBody.querySelector(".file-row-actions-menu:not([hidden])");
    if (event.key === "Escape" && openFileActionsMenu instanceof HTMLElement) {
        openFileActionsMenu.hidden = true;
        const actionsButton = openFileActionsMenu.previousElementSibling;
        actionsButton?.setAttribute("aria-expanded", "false");
        if (actionsButton instanceof HTMLButtonElement)
            actionsButton.focus();
        return;
    }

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
            renderBreadcrumbs(breadcrumbs, currentSection, currentPathSegments, navigateToPath);
            showFileListMessage(fileListBody, "Content shared with you will be shown here");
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

loadCurrentUser();
loadFiles(fileListBody, () => currentSection, () => currentPathSegments, navigateToPath);
renderBreadcrumbs(breadcrumbs, currentSection, currentPathSegments, navigateToPath);