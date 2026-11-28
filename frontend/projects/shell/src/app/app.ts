import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { FEDERATION_MANIFEST, RUNTIME_CONFIG } from './core/config/config-tokens';
import { availableModules } from './core/federation/shell-modules';

@Component({
  selector: 'erp-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  templateUrl: './app.html',
  styleUrl: './app.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  protected readonly config = inject(RUNTIME_CONFIG);
  protected readonly modules = availableModules(inject(FEDERATION_MANIFEST));
}
