import { classifyDevice } from './device';

describe('classifyDevice', () => {
  it('treats mouse/trackpad devices as desktop even in a narrow window', () => {
    expect(classifyDevice(false, 1440, 900)).toBe('desktop');
    expect(classifyDevice(false, 390, 844)).toBe('desktop');
  });

  it('keeps a phone a phone in portrait and landscape', () => {
    expect(classifyDevice(true, 390, 844)).toBe('phone');
    expect(classifyDevice(true, 932, 430)).toBe('phone');
  });

  it('classifies iPads and Android tablets as tablets in either orientation', () => {
    expect(classifyDevice(true, 820, 1180)).toBe('tablet');
    expect(classifyDevice(true, 1366, 1024)).toBe('tablet');
    expect(classifyDevice(true, 800, 1280)).toBe('tablet');
  });

  it('treats large touch screens (e.g. touch monitors) as desktop', () => {
    expect(classifyDevice(true, 1920, 1200)).toBe('desktop');
  });
});
