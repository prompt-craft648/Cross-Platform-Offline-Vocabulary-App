import { describe, expect, it } from 'vitest';
import {
  listRankedEnglishVoices,
  pickBestVoice,
  scoreEnglishVoice,
  type VoiceLike,
} from './speech';

const MOCK_VOICES: VoiceLike[] = [
  {
    name: 'Albert',
    lang: 'en-US',
    localService: true,
    voiceURI: 'com.apple.speech.synthesis.voice.Albert',
  },
  {
    name: 'Microsoft David - English (United States)',
    lang: 'en-US',
    localService: true,
    voiceURI: 'Microsoft David',
  },
  {
    name: 'Microsoft Zira - English (United States)',
    lang: 'en-US',
    localService: true,
    voiceURI: 'Microsoft Zira',
  },
  {
    name: 'Google US English',
    lang: 'en-US',
    localService: false,
    voiceURI: 'Google US English',
  },
  {
    name: 'Microsoft Aria Online (Natural) - English (United States)',
    lang: 'en-US',
    localService: false,
    voiceURI: 'Microsoft Aria Online (Natural)',
  },
  {
    name: 'Microsoft Sonia Online (Natural) - English (United Kingdom)',
    lang: 'en-GB',
    localService: false,
    voiceURI: 'Microsoft Sonia Online (Natural)',
  },
  {
    name: 'Samantha (Enhanced)',
    lang: 'en-US',
    localService: true,
    voiceURI: 'Samantha Enhanced',
  },
  {
    name: 'Fred',
    lang: 'en-US',
    localService: true,
    voiceURI: 'Fred',
  },
];

describe('Speech voice quality ranking & offline fallback', () => {
  it('heavily penalizes novelty robotic voices like Albert and Fred', () => {
    const albert = scoreEnglishVoice(MOCK_VOICES[0], 'en-US');
    const fred = scoreEnglishVoice(MOCK_VOICES[7], 'en-US');
    const aria = scoreEnglishVoice(MOCK_VOICES[4], 'en-US');
    expect(albert.tier).toBe('robotic');
    expect(fred.tier).toBe('robotic');
    expect(aria.tier).toBe('natural');
    expect(aria.score).toBeGreaterThan(albert.score + 200);
  });

  it('prefers Natural/Enhanced/Google voices over legacy Microsoft David', () => {
    const rankedUS = listRankedEnglishVoices('en-US', MOCK_VOICES);
    const topNames = rankedUS.slice(0, 3).map((v) => v.name);
    expect(topNames).toContain('Samantha (Enhanced)');
    expect(topNames).toContain(
      'Microsoft Aria Online (Natural) - English (United States)'
    );

    const davidIdx = rankedUS.findIndex((v) => v.name.includes('David'));
    const ziraIdx = rankedUS.findIndex((v) => v.name.includes('Zira'));
    expect(ziraIdx).toBeLessThan(davidIdx);
  });

  it('matches British accent when en-GB is requested', () => {
    const chosen = pickBestVoice(MOCK_VOICES, 'en-GB');
    expect(chosen?.name).toContain('Sonia');
  });

  it('falls back to the highest-quality local voice in offline mode (never David/Albert when Enhanced/Zira exists)', () => {
    const offlineBest = pickBestVoice(MOCK_VOICES, 'en-US', { localOnly: true });
    expect(offlineBest?.localService).toBe(true);
    expect(offlineBest?.name).toBe('Samantha (Enhanced)');

    const windowsOnly = MOCK_VOICES.filter((v) => v.name.startsWith('Microsoft'));
    const winOffline = pickBestVoice(windowsOnly, 'en-US', { localOnly: true });
    expect(winOffline?.name).toContain('Zira');
  });

  it('respects manual preferredVoiceURI when available, and falls back when localOnly blocks a cloud voice', () => {
    const manual = pickBestVoice(MOCK_VOICES, 'en-US', {
      preferredVoiceURI: 'Google US English',
    });
    expect(manual?.voiceURI).toBe('Google US English');

    const manualOfflineFallback = pickBestVoice(MOCK_VOICES, 'en-US', {
      preferredVoiceURI: 'Google US English',
      localOnly: true,
    });
    expect(manualOfflineFallback?.localService).toBe(true);
    expect(manualOfflineFallback?.name).toBe('Samantha (Enhanced)');
  });
});
