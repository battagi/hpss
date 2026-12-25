import { Component, Input } from "@angular/core";

@Component({
  selector: "app-ui-button",
  standalone: true,
  templateUrl: "./ui-button.component.html",
})
export class UiButtonComponent {
  @Input({ required: true }) type: "button" | "submit" = "button";
  @Input() disabled = false;
  @Input() loading = false;
  @Input() loadingLabel = "Loading...";
}
