@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.competitivewords.web

private fun registerGlobalBridge(
    init: (Double) -> String,
    loadLexicon: (String, String, String) -> String,
    startMode: (String) -> String,
    getState: () -> String,
    getStateForSeat: (Int) -> String,
    previewMove: (String) -> String,
    previewSeatMove: (Int, String) -> String,
    playMove: (String) -> String,
    swapTiles: (String) -> String,
    passTurn: () -> String,
    resignMatch: () -> String,
    applySeatAction: (Int, String) -> String,
    tickSession: (Int) -> String,
    computeAiTurn: (Int) -> String,
    suggestHint: (Int) -> String,
    suggestSeatHint: (Int, Int) -> String,
    sortRack: (String) -> String,
    sortSeatRack: (Int, String) -> String,
    getBagTracker: () -> String,
    getBagTrackerForSeat: (Int) -> String,
    inspectSquare: (Int, Int) -> String,
    lookupWord: (String) -> String,
    lookupWordInLanguage: (String, String) -> String,
    previewBonusLayout: (String) -> String,
    getTileDistribution: (String) -> String,
    parseBoardPattern: (String) -> String,
    exportBoardPatternAscii: (String) -> String,
    exportMatchReplay: () -> String,
    replayStep: (String) -> String
): Unit = js(
    """{
        const api = {
            init,
            loadLexicon,
            startMode,
            getState,
            getStateForSeat,
            previewMove,
            previewSeatMove,
            playMove,
            swapTiles,
            passTurn,
            resignMatch,
            applySeatAction,
            tickSession,
            computeAiTurn,
            suggestHint,
            suggestSeatHint,
            sortRack,
            sortSeatRack,
            getBagTracker,
            getBagTrackerForSeat,
            inspectSquare,
            lookupWord,
            lookupWordInLanguage,
            previewBonusLayout,
            getTileDistribution,
            parseBoardPattern,
            exportBoardPatternAscii,
            exportMatchReplay,
            replayStep
        };
        globalThis.cwWasm = api;
        if (typeof globalThis.dispatchEvent === 'function' && typeof CustomEvent === 'function') {
            globalThis.dispatchEvent(new CustomEvent('cw-wasm-ready', { detail: api }));
        }
    }"""
)

fun main() {
    registerGlobalBridge(
        init = WasmGameController::init,
        loadLexicon = WasmGameController::loadLexicon,
        startMode = WasmGameController::startMode,
        getState = WasmGameController::getState,
        getStateForSeat = WasmGameController::getStateForSeat,
        previewMove = WasmGameController::previewMove,
        previewSeatMove = WasmGameController::previewSeatMove,
        playMove = WasmGameController::playMove,
        swapTiles = WasmGameController::swapTiles,
        passTurn = WasmGameController::passTurn,
        resignMatch = WasmGameController::resignMatch,
        applySeatAction = WasmGameController::applySeatAction,
        tickSession = WasmGameController::tickSession,
        computeAiTurn = WasmGameController::computeAiTurn,
        suggestHint = WasmGameController::suggestHint,
        suggestSeatHint = WasmGameController::suggestSeatHint,
        sortRack = WasmGameController::sortRack,
        sortSeatRack = WasmGameController::sortSeatRack,
        getBagTracker = WasmGameController::getBagTracker,
        getBagTrackerForSeat = WasmGameController::getBagTrackerForSeat,
        inspectSquare = WasmGameController::inspectSquare,
        lookupWord = WasmGameController::lookupWord,
        lookupWordInLanguage = WasmGameController::lookupWordInLanguage,
        previewBonusLayout = WasmGameController::previewBonusLayout,
        getTileDistribution = WasmGameController::getTileDistribution,
        parseBoardPattern = WasmGameController::parseBoardPattern,
        exportBoardPatternAscii = WasmGameController::exportBoardPatternAscii,
        exportMatchReplay = WasmGameController::exportMatchReplay,
        replayStep = WasmGameController::replayStep
    )
}
