import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormsModule } from '@angular/forms';
import { UiSelect } from './ui-select';

@Component({
  imports: [FormsModule, UiSelect],
  template: `<app-select [(ngModel)]="value" [options]="options" ariaLabel="Sort by" />`,
})
class Host {
  value: string = 'b';
  options = [{ value: 'a', label: 'Alpha' }, { value: 'b', label: 'Bravo' }, { value: 'c', label: 'Charlie' }];
}

describe('UiSelect', () => {
  async function render() {
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const trigger = fixture.nativeElement.querySelector('[role="combobox"]') as HTMLButtonElement;
    return { fixture, trigger, host: fixture.componentInstance };
  }

  it('shows the selected label and picks an option with the mouse', async () => {
    const { fixture, trigger, host } = await render();
    expect(trigger.textContent).toContain('Bravo');
    trigger.click();
    fixture.detectChanges();
    const options = fixture.nativeElement.querySelectorAll('[role="option"]') as NodeListOf<HTMLElement>;
    expect(options.length).toBe(3);
    expect(options[1].getAttribute('aria-selected')).toBe('true');
    options[2].click();
    fixture.detectChanges();
    expect(host.value).toBe('c');
    expect(fixture.nativeElement.querySelector('[role="listbox"]')).toBeNull();
  });

  it('supports keyboard selection and Escape', async () => {
    const { fixture, trigger, host } = await render();
    const key = (name: string) => { trigger.dispatchEvent(new KeyboardEvent('keydown', { key: name, bubbles: true })); fixture.detectChanges(); };
    key('ArrowDown');
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    key('ArrowUp');
    key('Enter');
    expect(host.value).toBe('a');
    key('Enter');
    key('Escape');
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(host.value).toBe('a');
  });
});
