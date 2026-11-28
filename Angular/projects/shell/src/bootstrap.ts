import { bootstrapApplication } from '@angular/platform-browser';
import { App } from './app/app';
import { createAppConfig, ShellStartup } from './app/app.config';

export function bootstrap(startup: ShellStartup): Promise<unknown> {
  return bootstrapApplication(App, createAppConfig(startup));
}
