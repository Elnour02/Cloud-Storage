import { getPreviewPath, isPreviewableMimeType } from "/static/files-list.js";

const fileName = document.querySelector(".preview-file-name");
const closeButton = document.querySelector(".preview-close");
const previousButton = document.querySelector(".preview-previous");
const nextButton = document.querySelector(".preview-next");
const message = document.querySelector(".preview-message");
const textPreview = document.querySelector(".preview-text");
const frame = document.querySelector(".preview-frame");
const image = document.querySelector(".preview-image");
const video = document.querySelector(".preview-video");
const previewMatch = window.location.pathname.match(/^\/preview\/.+-([1-9]\d*)\/(root|[1-9]\d*)$/);

if (
    !(fileName instanceof HTMLParagraphElement) ||
    !(closeButton instanceof HTMLButtonElement) ||
    !(previousButton instanceof HTMLButtonElement) ||
    !(nextButton instanceof HTMLButtonElement) ||
    !(message instanceof HTMLParagraphElement) ||
    !(textPreview instanceof HTMLPreElement) ||
    !(frame instanceof HTMLIFrameElement) ||
    !(image instanceof HTMLImageElement) ||
    !(video instanceof HTMLVideoElement)
) {
    throw new Error("The file preview could not be initialized");
}

const returnStorageKey = "filePreviewReturn";
const currentFileId = previewMatch?.[1];
const parentFolderId = previewMatch?.[2];
let files = [];
let currentIndex = -1;
let returnPath = null;
let textRequestController = null;

function updateReturnLocation(fileId) {
    if (!returnPath)
        return;

    try {
        sessionStorage.setItem(returnStorageKey, JSON.stringify({ fileId, path: returnPath }));
    }
    catch (error) {
        console.error("Unable to update the file preview return location:", error);
    }
}

function loadReturnLocation() {
    try {
        const storedReturn = sessionStorage.getItem(returnStorageKey);
        if (!storedReturn)
            return;

        const returnDetails = JSON.parse(storedReturn);
        if (
            returnDetails.fileId === currentFileId &&
            typeof returnDetails.path === "string" &&
            /^\/files(?:\/|$)/.test(returnDetails.path)
        ) {
            returnPath = returnDetails.path;
        }
    }
    catch (error) {
        console.error("Unable to read the file preview return location:", error);
    }
}

function renderCurrentFile(updateHistory = false) {
    const file = files[currentIndex];
    if (!file)
        return;

    const previewUrl = `/api/files/${encodeURIComponent(file.id)}/view`;
    textRequestController?.abort();
    textRequestController = null;
    frame.removeAttribute("src");
    frame.dataset.fileId = "";
    frame.hidden = true;
    textPreview.hidden = true;
    textPreview.textContent = "";
    image.hidden = true;
    video.hidden = true;
    image.removeAttribute("src");
    video.pause();
    video.removeAttribute("src");
    video.load();

    fileName.textContent = file.name;
    document.title = `${file.name} - Preview`;
    message.hidden = true;

    if (file.mimeType.startsWith("image/")) {
        image.alt = file.name;
        image.dataset.fileId = file.id;
        image.src = previewUrl;
    }
    else if (file.mimeType.startsWith("video/")) {
        video.dataset.fileId = file.id;
        video.hidden = false;
        video.src = previewUrl;
        video.load();
    }
    else if (file.mimeType.startsWith("text/")) {
        loadTextPreview(file.id, previewUrl);
    }
    else {
        frame.dataset.fileId = file.id;
        frame.src = previewUrl;
    }

    previousButton.disabled = currentIndex === 0;
    nextButton.disabled = currentIndex === files.length - 1;
    updateReturnLocation(file.id);

    if (updateHistory)
        window.history.pushState({}, "", getPreviewPath(file, parentFolderId));
}

async function loadTextPreview(fileId, previewUrl) {
    const controller = new AbortController();
    textRequestController = controller;
    message.textContent = "Loading preview...";
    message.hidden = false;

    try {
        const response = await fetch(previewUrl, { signal: controller.signal });
        if (response.status === 401) {
            window.location.assign("/");
            return;
        }
        if (!response.ok)
            throw new Error(`Text preview request failed with status ${response.status}`);

        const contents = await response.text();
        if (controller.signal.aborted || files[currentIndex]?.id !== fileId)
            return;

        textPreview.textContent = contents;
        textPreview.hidden = false;
        message.hidden = true;
    }
    catch (error) {
        if (controller.signal.aborted)
            return;

        console.error("Unable to load text preview:", error);
        if (files[currentIndex]?.id !== fileId)
            return;

        message.textContent = "Unable to load this text preview\nPlease try again later";
        message.hidden = false;
    }
    finally {
        if (textRequestController === controller)
            textRequestController = null;
    }
}

function showMessage(text) {
    textRequestController?.abort();
    textRequestController = null;
    message.textContent = text;
    message.hidden = false;
    textPreview.hidden = true;
    frame.hidden = true;
    image.hidden = true;
    video.pause();
    video.hidden = true;
    previousButton.disabled = true;
    nextButton.disabled = true;
}

function closePreview() {
    if (returnPath) {
        try {
            sessionStorage.removeItem(returnStorageKey);
        }
        catch (error) {
            console.error("Unable to clear the file preview return location:", error);
        }
        window.location.assign(returnPath);
        return;
    }

    window.location.assign("/files");
}

async function loadPreviewFiles() {
    if (!currentFileId || !parentFolderId) {
        showMessage("Unable to open this preview\nPlease try again later");
        return;
    }

    try {
        const endpoint = parentFolderId === "root" ? "/api/files" : `/api/files/${parentFolderId}`;
        const response = await fetch(endpoint);
        if (response.status === 401) {
            window.location.assign("/");
            return;
        }
        if (!response.ok)
            throw new Error(`File request failed with status ${response.status}`);

        const directoryContents = await response.json();
        if (!Array.isArray(directoryContents))
            throw new Error("The file list response was not an array");

        directoryContents.forEach((file) => {
            if (typeof file.name !== "string" || typeof file.id !== "string" || !/^[1-9]\d*$/.test(file.id) || typeof file.isDirectory !== "boolean")
                throw new Error("The file list response contained an invalid item");
        
            if (!file.isDirectory && typeof file.mimeType !== "string")
                throw new Error("The file list response contained an invalid MIME type");
        });

        const requestedFile = directoryContents.find((file) => file.id === currentFileId);
        if (requestedFile && !requestedFile.isDirectory && !isPreviewableMimeType(requestedFile.mimeType)) {
            window.location.assign(`/api/files/${encodeURIComponent(requestedFile.id)}/download`);
            return;
        }

        files = directoryContents.filter((file) => !file.isDirectory && isPreviewableMimeType(file.mimeType));
        currentIndex = files.findIndex((file) => file.id === currentFileId);
        if (currentIndex === -1) {
            showMessage("This file is no longer available in this folder");
            return;
        }

        renderCurrentFile();
    }
    catch (error) {
        console.error("Unable to load preview files:", error);
        showMessage("Unable to load this preview\nPlease try again later");
    }
}

function showMediaError(fileId, messageText) {
    if (files[currentIndex]?.id !== fileId)
        return;
    showMessage(messageText);
}

image.addEventListener("load", () => {
    if (image.dataset.fileId === files[currentIndex]?.id)
        image.hidden = false;
});

image.addEventListener("error", () => {
    showMediaError(image.dataset.fileId, "Unable to display this image");
});

video.addEventListener("error", () => {
    showMediaError(video.dataset.fileId, "Unable to play this video");
});

previousButton.addEventListener("click", () => {
    if (currentIndex > 0) {
        currentIndex -= 1;
        renderCurrentFile(true);
    }
});

nextButton.addEventListener("click", () => {
    if (currentIndex < files.length - 1) {
        currentIndex += 1;
        renderCurrentFile(true);
    }
});

closeButton.addEventListener("click", closePreview);

function handlePreviewKeydown(event) {
    if (event.key === "Escape") {
        event.preventDefault();
        closePreview();
    }
    else if (event.key === "ArrowLeft" && currentIndex > 0) {
        event.preventDefault();
        currentIndex -= 1;
        renderCurrentFile(true);
    }
    else if (event.key === "ArrowRight" && currentIndex < files.length - 1) {
        event.preventDefault();
        currentIndex += 1;
        renderCurrentFile(true);
    }
}

document.addEventListener("keydown", handlePreviewKeydown);

frame.addEventListener("load", () => {
    if (frame.dataset.fileId !== files[currentIndex]?.id)
        return;

    frame.hidden = false;
    const frameDocument = frame.contentDocument;
    frameDocument?.addEventListener("keydown", handlePreviewKeydown, true);
});

window.addEventListener("popstate", () => {
    const match = window.location.pathname.match(/^\/preview\/.+-([1-9]\d*)\/(root|[1-9]\d*)$/);
    if (!match || match[2] !== parentFolderId)
        return;

    const index = files.findIndex((file) => file.id === match[1]);
    if (index !== -1) {
        currentIndex = index;
        renderCurrentFile();
    }
});

loadReturnLocation();
loadPreviewFiles();
